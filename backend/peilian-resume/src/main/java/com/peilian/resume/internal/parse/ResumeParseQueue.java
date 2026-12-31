package com.peilian.resume.internal.parse;

/**
 * 简历解析队列命名约定（docs/02 4.1、ADR-0005）：
 * Stream 主队列与死信、消费组、延迟重试 ZSet。
 */
public final class ResumeParseQueue {

    /** 解析任务 Stream。 */
    public static final String STREAM = "stream:resume-parse";

    /** 死信 Stream（{@code stream:resume-parse:dead}）。 */
    public static final String DEAD_STREAM = STREAM + ":dead";

    /** 消费组。 */
    public static final String GROUP = "cg:resume-parse";

    /** 失败重试延迟队列（ZSet，score=到期毫秒时间戳）。 */
    public static final String DELAY_KEY = "delay:resume-parse";

    /** 消息字段：简历 ID。 */
    public static final String FIELD_RESUME_ID = "resumeId";

    /** 消息字段：已失败次数（首次投递缺省为 0）。 */
    public static final String FIELD_ATTEMPT = "attempt";

    private ResumeParseQueue() {
    }
}
