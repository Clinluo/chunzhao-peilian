package com.peilian.interview.internal.model;

/**
 * 回合类型（interview_turns.type，docs/03 3.3）。
 */
public enum TurnType {

    /** 正式题目 */
    QUESTION,
    /** 追问 */
    FOLLOWUP,
    /** 用户回答原文 */
    ANSWER,
    /** 系统消息（开场白/提示） */
    SYSTEM
}
