package com.peilian.interview.internal.session;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.entity.InterviewSession;
import com.peilian.interview.internal.mapper.InterviewSessionMapper;
import com.peilian.interview.internal.model.InterviewStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 会话状态机（docs/03 第 4 节、docs/06 第 5 节步骤 2，W2-04）。
 *
 * <p>合法迁移表（其余一律非法）：
 * <pre>
 * CREATED           → IN_PROGRESS, ABORTED
 * IN_PROGRESS       → IN_PROGRESS(答题推进), REPORT_GENERATING, ABORTED, TIMEOUT_CLOSED
 * REPORT_GENERATING → FINISHED, REPORT_FAILED
 * REPORT_FAILED     → REPORT_GENERATING
 * FINISHED / ABORTED / TIMEOUT_CLOSED → （终态，无出边）
 * </pre>
 *
 * <p>迁移 SQL 一律 {@code UPDATE ... WHERE id=? AND status=? AND version=?} 并
 * {@code SET version = version+1}（乐观锁）；影响 0 行说明状态已被并发修改，
 * 回查当前状态抛 {@code 40010 INTERVIEW_STATE_INVALID}（data 带当前状态，便于前端刷新）。
 */
@Component
public class SessionStateMachine {

    private static final Logger log = LoggerFactory.getLogger(SessionStateMachine.class);

    /** 合法迁移表：key = 起始状态，value = 允许到达的状态集合。 */
    private static final Map<InterviewStatus, Set<InterviewStatus>> TRANSITIONS;

    static {
        Map<InterviewStatus, Set<InterviewStatus>> m = new LinkedHashMap<>();
        m.put(InterviewStatus.CREATED, Set.of(InterviewStatus.IN_PROGRESS, InterviewStatus.ABORTED));
        m.put(InterviewStatus.IN_PROGRESS, Set.of(InterviewStatus.IN_PROGRESS,
                InterviewStatus.REPORT_GENERATING, InterviewStatus.ABORTED, InterviewStatus.TIMEOUT_CLOSED));
        m.put(InterviewStatus.REPORT_GENERATING, Set.of(InterviewStatus.FINISHED, InterviewStatus.REPORT_FAILED));
        m.put(InterviewStatus.REPORT_FAILED, Set.of(InterviewStatus.REPORT_GENERATING));
        m.put(InterviewStatus.FINISHED, Set.of());
        m.put(InterviewStatus.ABORTED, Set.of());
        m.put(InterviewStatus.TIMEOUT_CLOSED, Set.of());
        TRANSITIONS = Map.copyOf(m);
    }

    private final InterviewSessionMapper sessionMapper;

    public SessionStateMachine(InterviewSessionMapper sessionMapper) {
        this.sessionMapper = Objects.requireNonNull(sessionMapper, "sessionMapper");
    }

    /** 迁移是否合法（只查表，不发 SQL）。 */
    public boolean allowed(InterviewStatus from, InterviewStatus to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /**
     * 条件迁移：{@code UPDATE interview_sessions SET status=?, version=?+1 [, extra]
     * WHERE id=? AND status=? AND version=?}。
     *
     * @param sessionId       会话 ID
     * @param from            期望当前状态（乐观锁之一）
     * @param to              目标状态（必须在合法迁移表内）
     * @param expectedVersion 期望版本号（乐观锁之二）
     * @param extra           额外字段更新（如 currentSeq/startedAt），可空；在状态与 version 之后执行
     * @return 迁移后的会话最新行
     * @throws BizException 40010 目标状态不在迁移表内，或条件更新影响 0 行（并发修改/状态已变）
     */
    public InterviewSession transit(Long sessionId, InterviewStatus from, InterviewStatus to,
                                    Integer expectedVersion, Consumer<LambdaUpdateWrapper<InterviewSession>> extra) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(expectedVersion, "expectedVersion");
        if (!allowed(from, to)) {
            throw new BizException(ErrorCode.INTERVIEW_STATE_INVALID,
                    "非法状态迁移 " + from + " -> " + to,
                    conflictData(sessionId, currentStatus(sessionId), from, to));
        }
        LambdaUpdateWrapper<InterviewSession> wrapper = new LambdaUpdateWrapper<InterviewSession>()
                .eq(InterviewSession::getId, sessionId)
                .eq(InterviewSession::getStatus, from.name())
                .eq(InterviewSession::getVersion, expectedVersion)
                .set(InterviewSession::getStatus, to.name())
                .set(InterviewSession::getVersion, expectedVersion + 1);
        if (extra != null) {
            extra.accept(wrapper);
        }
        int rows = sessionMapper.update(null, wrapper);
        if (rows == 0) {
            log.warn("session transit conflict sessionId={} from={} to={} expectedVersion={}",
                    sessionId, from, to, expectedVersion);
            throw new BizException(ErrorCode.INTERVIEW_STATE_INVALID,
                    "面试状态已变化（当前 " + currentStatus(sessionId) + "），请刷新后重试",
                    conflictData(sessionId, currentStatus(sessionId), from, to));
        }
        return sessionMapper.selectById(sessionId);
    }

    /** 轻量活动时间刷新（不参与乐观锁，超时关闭 Worker 依据该字段）。 */
    public void touch(Long sessionId, LocalDateTime lastActiveAt) {
        Objects.requireNonNull(sessionId, "sessionId");
        sessionMapper.update(null, new LambdaUpdateWrapper<InterviewSession>()
                .eq(InterviewSession::getId, sessionId)
                .set(InterviewSession::getLastActiveAt, lastActiveAt));
    }

    /** 冲突响应 data：{sessionId, currentStatus, expectedFrom, targetStatus}。 */
    private static Map<String, Object> conflictData(Long sessionId, String currentStatus,
                                                    InterviewStatus from, InterviewStatus to) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("currentStatus", currentStatus);
        data.put("expectedFrom", from.name());
        data.put("targetStatus", to.name());
        return data;
    }

    private String currentStatus(Long sessionId) {
        InterviewSession current = sessionMapper.selectById(sessionId);
        return current == null ? "NOT_FOUND" : current.getStatus();
    }

    /** 只读暴露迁移表（测试与文档核对用）。 */
    public static Set<InterviewStatus> targetsOf(InterviewStatus from) {
        return TRANSITIONS.getOrDefault(from, Set.of());
    }
}
