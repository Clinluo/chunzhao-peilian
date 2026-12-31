package com.peilian.resume.internal.parse;

import com.peilian.common.task.DelayTask;
import com.peilian.common.task.StreamTask;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.config.ResumeParseProperties;
import com.peilian.resume.internal.mapper.ResumeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 简历解析 Worker（单调度线程串行消费，docs/02 4.1、ADR-0005）：
 * <ul>
 *   <li>消费 stream:resume-parse 消费组 cg:resume-parse 的新消息（XREADGROUP，每次最多 5 条），处理完 XACK；</li>
 *   <li>派发到期重试：从延迟 ZSet 领取到期任务重新 XADD；</li>
 *   <li>每 {@code claim-interval-ms} 用 XCLAIM 接管空闲超过 {@code claim-idle} 的 pending 消息（Worker 崩溃兜底）；</li>
 *   <li>每 {@code compensate-interval-ms} 扫描 PENDING 超时的简历重新入队（入队失败/Redis 丢消息兜底）。</li>
 * </ul>
 * 处理中若发生未预期异常（如数据库故障），不 ACK，消息留在 pending，空闲超阈值后由接管逻辑重放（至少一次）。
 * 业务失败的重试/死信/状态推进由 {@link ResumeParseProcessor} 负责。
 */
@Component
public class ResumeParseWorker {

    private static final Logger log = LoggerFactory.getLogger(ResumeParseWorker.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int BATCH_LIMIT = 5;
    private static final int CLAIM_BATCH = 20;
    private static final int COMPENSATE_BATCH = 20;

    private final TaskQueue taskQueue;
    private final ResumeParseProcessor processor;
    private final ResumeMapper resumeMapper;
    private final ResumeParseProperties properties;
    private final Clock clock;
    private final String consumerName;

    private volatile boolean groupReady = false;
    private volatile long lastClaimAt = 0L;
    private volatile long lastCompensateAt = 0L;

    @Autowired
    public ResumeParseWorker(TaskQueue taskQueue, ResumeParseProcessor processor, ResumeMapper resumeMapper,
                             ResumeParseProperties properties) {
        this(taskQueue, processor, resumeMapper, properties, Clock.system(ZONE),
                "parse-" + UUID.randomUUID().toString().substring(0, 8));
    }

    ResumeParseWorker(TaskQueue taskQueue, ResumeParseProcessor processor, ResumeMapper resumeMapper,
                      ResumeParseProperties properties, Clock clock, String consumerName) {
        this.taskQueue = taskQueue;
        this.processor = processor;
        this.resumeMapper = resumeMapper;
        this.properties = properties;
        this.clock = clock;
        this.consumerName = consumerName;
    }

    /**
     * 定时调度入口：受 {@code peilian.resume.parse.enabled} 开关控制。
     */
    @Scheduled(fixedDelayString = "${peilian.resume.parse.poll-interval-ms:300}",
            initialDelayString = "${peilian.resume.parse.initial-delay-ms:1000}")
    public void scheduledTick() {
        if (!properties.isEnabled()) {
            return;
        }
        tick();
    }

    /**
     * 执行一个调度周期：派发延迟重试 → 按间隔接管 pending → 消费新消息 → 按间隔补偿 PENDING 简历。
     * 所有 Redis/DB 异常在此捕获并记录日志，保证调度线程不中断（下一个周期继续重试）。
     * 供 {@link #scheduledTick()} 与测试/运维手动驱动直接调用，不受 enabled 开关限制。
     */
    public void tick() {
        if (!groupReady) {
            try {
                taskQueue.ensureGroup(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP);
                groupReady = true;
            } catch (RuntimeException e) {
                log.warn("resume parse worker: queue not ready, will retry: {}", e.toString());
                return;
            }
        }
        try {
            dispatchDueRetries();
        } catch (RuntimeException e) {
            log.warn("resume parse dispatch due retries failed: {}", e.toString());
        }
        long now = System.currentTimeMillis();
        if (now - lastClaimAt >= properties.getClaimIntervalMs()) {
            lastClaimAt = now;
            try {
                claimStale();
            } catch (RuntimeException e) {
                log.warn("resume parse claim stale failed: {}", e.toString());
            }
        }
        try {
            consumeAvailable();
        } catch (RuntimeException e) {
            log.warn("resume parse consume failed: {}", e.toString());
        }
        now = System.currentTimeMillis();
        if (now - lastCompensateAt >= properties.getCompensateIntervalMs()) {
            lastCompensateAt = now;
            try {
                compensatePending();
            } catch (RuntimeException e) {
                log.warn("resume parse compensate pending failed: {}", e.toString());
            }
        }
    }

    // ---------- 调度步骤（包内可见，便于单测直接调用） ----------

    /** 领取到期的延迟重试任务并重新投递；投递失败则延迟 1s 再排。 */
    int dispatchDueRetries() {
        List<DelayTask> due = taskQueue.pollDueDelayed(ResumeParseQueue.DELAY_KEY, CLAIM_BATCH);
        if (due == null || due.isEmpty()) {
            return 0;
        }
        int published = 0;
        for (DelayTask task : due) {
            String stream = task.stream() == null || task.stream().isBlank() ? ResumeParseQueue.STREAM : task.stream();
            try {
                taskQueue.publish(stream, task.payload());
                published++;
            } catch (RuntimeException e) {
                log.warn("resume parse delayed task republish failed, reschedule in 1s: {}", e.toString());
                try {
                    taskQueue.scheduleRetry(ResumeParseQueue.DELAY_KEY, stream, task.payload(), 1000L);
                } catch (RuntimeException again) {
                    log.error("resume parse delayed task reschedule failed: {}", again.toString());
                }
            }
        }
        return published;
    }

    /** 接管空闲超阈值的 pending 消息并处理（Worker 崩溃重启后的兜底）。 */
    int claimStale() {
        List<StreamTask> claimed = taskQueue.claimStale(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP,
                consumerName, properties.getClaimIdle(), CLAIM_BATCH);
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        for (StreamTask task : claimed) {
            handleTask(task);
        }
        return claimed.size();
    }

    /** 消费新消息，最多 {@link #BATCH_LIMIT} 条。返回处理条数（不保证成功，成功与否由处理器决定）。 */
    int consumeAvailable() {
        int handled = 0;
        while (handled < BATCH_LIMIT) {
            List<StreamTask> tasks = taskQueue.poll(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, consumerName, 1);
            if (tasks == null || tasks.isEmpty()) {
                break;
            }
            for (StreamTask task : tasks) {
                handleTask(task);
                handled++;
            }
        }
        return handled;
    }

    /** 扫描长期 PENDING 的简历重新入队（补偿入队失败或消息丢失）。 */
    int compensatePending() {
        LocalDateTime cutoff = LocalDateTime.now(clock).minus(Duration.ofMillis(properties.getCompensateAfterMs()));
        List<Long> ids = resumeMapper.selectStalePendingIds(cutoff, COMPENSATE_BATCH);
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        int published = 0;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            taskQueue.publish(ResumeParseQueue.STREAM,
                    Map.of(ResumeParseQueue.FIELD_RESUME_ID, String.valueOf(id)));
            log.info("resume parse task re-enqueued by compensation resumeId={}", id);
            published++;
        }
        return published;
    }

    // ---------- 单条消息处理 ----------

    private void handleTask(StreamTask task) {
        boolean processed = false;
        int attempt = 0;
        try {
            Long resumeId = parseResumeId(task.field(ResumeParseQueue.FIELD_RESUME_ID));
            if (resumeId == null) {
                log.warn("resume parse task with invalid payload, move to dead recordId={} payload={}",
                        task.recordId(), task.payload());
                taskQueue.publishDead(ResumeParseQueue.STREAM, task.payload(), "invalid payload: missing or invalid resumeId");
            } else {
                attempt = parseAttempt(task.field(ResumeParseQueue.FIELD_ATTEMPT));
                processor.process(resumeId, attempt);
            }
            processed = true;
        } catch (RuntimeException e) {
            // 未预期异常（如数据库不可用）：不 ACK，待 pending 接管重放
            log.error("resume parse task processing error, will stay pending recordId={} attempt={} err={}",
                    task.recordId(), attempt, e.toString());
        }
        if (processed) {
            try {
                taskQueue.ack(ResumeParseQueue.STREAM, ResumeParseQueue.GROUP, task.recordId());
            } catch (RuntimeException e) {
                // ACK 失败消息会留在 pending，空闲超阈值后被接管重放；处理器幂等
                log.warn("resume parse task ack failed recordId={} err={}", task.recordId(), e.toString());
            }
        }
    }

    private static Long parseResumeId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(raw.strip());
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseAttempt(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            int value = Integer.parseInt(raw.strip());
            return Math.max(0, Math.min(value, 100));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
