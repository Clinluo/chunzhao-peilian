package com.peilian.interview.internal.model;

/**
 * 回合状态（interview_turns.status，docs/03 3.3）。
 * GENERATING → READY | FAILED；FAILED 重试时重新置 GENERATING（W3 流式）。
 */
public enum TurnStatus {

    /** 生成中（预建回合） */
    GENERATING,
    /** 内容就绪 */
    READY,
    /** 生成失败（可重试） */
    FAILED
}
