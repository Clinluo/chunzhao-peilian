package com.peilian.interview.internal.model;

import java.util.Set;

/**
 * 面试会话状态（interview_sessions.status，docs/03 第 4 节状态机）。
 * 数据库存英文常量；合法迁移表见 {@code SessionStateMachine.TRANSITIONS}。
 */
public enum InterviewStatus {

    /** 已创建（首题未就绪） */
    CREATED,
    /** 进行中（首题已就绪，答题/追问） */
    IN_PROGRESS,
    /** 报告生成中 */
    REPORT_GENERATING,
    /** 已完成（报告入库） */
    FINISHED,
    /** 用户放弃 */
    ABORTED,
    /** 空闲超时关闭 */
    TIMEOUT_CLOSED,
    /** 报告生成失败（可重试） */
    REPORT_FAILED;

    /** 进行中的会话（新开面试会被 40009 拦截）。 */
    public boolean active() {
        return this == IN_PROGRESS || this == REPORT_GENERATING;
    }

    /** 终态（不再发生任何迁移）。 */
    public boolean terminal() {
        return Set.of(FINISHED, ABORTED, TIMEOUT_CLOSED).contains(this);
    }
}
