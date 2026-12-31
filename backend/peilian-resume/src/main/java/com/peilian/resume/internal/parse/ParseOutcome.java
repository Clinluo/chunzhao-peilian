package com.peilian.resume.internal.parse;

/** 单次解析处理的结果（供 Worker 记录日志/测试断言）。 */
public enum ParseOutcome {
    /** 解析成功并落库为 PARSED。 */
    PARSED,
    /** 失败但已安排延迟重试。 */
    RETRYING,
    /** 失败且不再重试（已置 FAILED 并写死信）。 */
    FAILED,
    /** 简历不存在、已删除、已是终态或处理期间被删除：忽略。 */
    SKIPPED
}
