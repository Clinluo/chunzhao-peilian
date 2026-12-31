package com.peilian.ai.api;

/**
 * AI 调用场景（对应 prompt_templates.scene 与 llm_call_logs.scene）。
 * W1 只用到 RESUME_PARSE；其余场景在 W2-W4 接入，先固定枚举值避免后续改名。
 */
public enum AiScene {
    /** 简历结构化解析 */
    RESUME_PARSE,
    /** 简历与 JD 诊断 */
    RESUME_DIAG,
    /** 面试出题 */
    Q_GEN,
    /** 追问判定与生成 */
    FOLLOWUP,
    /** 面试报告 */
    REPORT,
    /** 对话摘要压缩 */
    SUMMARY,
    /** 内容审核 */
    MODERATION,
    /** 向量化（EmbeddingService 使用） */
    EMBEDDING
}
