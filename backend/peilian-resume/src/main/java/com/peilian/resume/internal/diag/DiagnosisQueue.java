package com.peilian.resume.internal.diag;

/**
 * 简历诊断队列命名约定（沿用 ADR-0005 的 Stream 方案，W2-05）：
 * 主队列 + 死信 + 消费组。诊断业务失败不重试（直接 FAILED 终态，用户可重新发起），
 * 因此不设延迟重试 ZSet；Worker 崩溃兜底由 pending 接管（XCLAIM）承担，重放处理幂等。
 */
public final class DiagnosisQueue {

    /** 诊断任务 Stream。 */
    public static final String STREAM = "stream:resume-diag";

    /** 死信 Stream（{@code stream:resume-diag:dead}）。 */
    public static final String DEAD_STREAM = STREAM + ":dead";

    /** 消费组。 */
    public static final String GROUP = "cg:resume-diag";

    /** 消息字段：诊断 ID。 */
    public static final String FIELD_DIAGNOSIS_ID = "diagnosisId";

    private DiagnosisQueue() {
    }
}
