package com.peilian.ai.internal.prompt;

import java.time.LocalDateTime;

/**
 * 某场景当前 ACTIVE 的 Prompt 模板（PromptRegistry 缓存的最小载荷）。
 *
 * @param code        模板编码
 * @param version     版本号（记账写 llm_call_logs.prompt_version）
 * @param content     模板正文，占位符 {@code {{name}}}
 * @param activatedAt 启用时间
 */
public record ActivePrompt(String code,
                           String version,
                           String content,
                           LocalDateTime activatedAt) {
}
