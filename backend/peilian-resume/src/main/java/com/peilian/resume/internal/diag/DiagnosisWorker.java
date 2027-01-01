package com.peilian.resume.internal.diag;

import com.peilian.common.task.StreamTask;
import com.peilian.common.task.TaskQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * 简历诊断 Worker（单调度线程串行消费，W2-05）：
 * <ul>
 *   <li>消费 stream:resume-diag 消费组 cg:resume-diag 的新消息（XREADGROUP，每次最多 5 条），
 *       处理完 ACK；</li>
 *   <li>每 {@code claim-interval-ms} 用 XCLAIM 接管空闲超过 {@code claim-idle} 的 pending 消息
 *       （Worker 崩溃兜底；诊断失败为业务终态会幂等跳过）。</li>
 * </ul>
 * 与解析 Worker 的差异：诊断业务失败不重试（FAILED 终态 + 用户可重新发起），故无延迟重试与补偿扫描。
 * 所有 Redis/DB 异常在此捕获并记录日志，保证调度线程不中断。
 */
@Component
public class DiagnosisWorker {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisWorker.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int BATCH_LIMIT = 5;
    private static final int CLAIM_BATCH = 20;

    private final TaskQueue taskQueue;
    private final DiagnosisProcessor processor;
    private final DiagnosisProperties properties;
    private final Clock clock;
    private final String consumerName;

    private volatile boolean groupReady = false;
    private volatile long lastClaimAt = 0L;

    @Autowired
    public DiagnosisWorker(TaskQueue taskQueue, DiagnosisProcessor processor, DiagnosisProperties properties) {
        this(taskQueue, processor, properties, Clock.system(ZONE),
                "diag-" + UUID.randomUUID().toString().substring(0, 8));
    }

    DiagnosisWorker(TaskQueue taskQueue, DiagnosisProcessor processor, DiagnosisProperties properties,
                    Clock clock, String consumerName) {
        this.taskQueue = taskQueue;
        this.processor = processor;
        this.properties = properties;
        this.clock = clock;
        this.consumerName = consumerName;
    }

    /**
     * 定时调度入口：受 {@code peilian.resume.diag.enabled} 开关控制。
     */
    @Scheduled(fixedDelayString = "${peilian.resume.diag.poll-interval-ms:300}",
            initialDelayString = "${peilian.resume.diag.initial-delay-ms:1000}")
    public void scheduledTick() {
        if (!properties.isEnabled()) {
            return;
        }
        tick();
    }

    /**
     * 执行一个调度周期：按间隔接管 pending → 消费新消息。
     * 供 {@link #scheduledTick()} 与测试/运维手动驱动直接调用，不受 enabled 开关限制。
     */
    public void tick() {
        if (!groupReady) {
            try {
                taskQueue.ensureGroup(DiagnosisQueue.STREAM, DiagnosisQueue.GROUP);
                groupReady = true;
            } catch (RuntimeException e) {
                log.warn("ensure diag group failed, retry next tick: {}", e.getMessage());
                return;
            }
        }
        claimStaleIfNeeded();
        consumeNew();
    }

    private void claimStaleIfNeeded() {
        long now = clock.millis();
        if (now - lastClaimAt < properties.getClaimIntervalMs()) {
            return;
        }
        lastClaimAt = now;
        try {
            List<StreamTask> claimed = taskQueue.claimStale(
                    DiagnosisQueue.STREAM, DiagnosisQueue.GROUP, consumerName,
                    properties.getClaimIdle(), CLAIM_BATCH);
            for (StreamTask task : claimed) {
                handle(task);
            }
        } catch (RuntimeException e) {
            log.warn("claim stale diag tasks failed: {}", e.getMessage());
        }
    }

    private void consumeNew() {
        List<StreamTask> tasks;
        try {
            tasks = taskQueue.poll(DiagnosisQueue.STREAM, DiagnosisQueue.GROUP, consumerName, BATCH_LIMIT);
        } catch (RuntimeException e) {
            log.warn("poll diag stream failed: {}", e.getMessage());
            return;
        }
        for (StreamTask task : tasks) {
            handle(task);
        }
    }

    private void handle(StreamTask task) {
        Long diagnosisId = parseId(task);
        if (diagnosisId == null) {
            // 无法解析的消息直接 ACK 丢弃（写死信便于排查）
            try {
                taskQueue.publishDead(DiagnosisQueue.STREAM,
                        task.payload(), "missing or invalid diagnosisId");
            } catch (RuntimeException e) {
                log.warn("publish dead diag task failed: {}", e.getMessage());
            }
            ackQuietly(task);
            return;
        }
        boolean terminal = processor.process(diagnosisId);
        if (terminal) {
            ackQuietly(task);
        }
        // 非终态（基础设施异常）不 ACK，留 pending 由接管重放
    }

    private Long parseId(StreamTask task) {
        String raw = task.payload() == null ? null : task.payload().get(DiagnosisQueue.FIELD_DIAGNOSIS_ID);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void ackQuietly(StreamTask task) {
        try {
            taskQueue.ack(DiagnosisQueue.STREAM, DiagnosisQueue.GROUP, task.recordId());
        } catch (RuntimeException e) {
            log.warn("ack diag task failed (will be reclaimed and replayed idempotently): {}", e.getMessage());
        }
    }
}
