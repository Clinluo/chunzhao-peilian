package com.peilian.ai.api;

/**
 * 一次同步对话调用的结果（引用用量与耗时，供记账与排障）。
 *
 * @param content          模型返回文本（结构化场景下为 JSON 字符串，仍需调用方校验）
 * @param provider         实际使用的供应商（mock / deepseek / ...）
 * @param model            实际使用的模型
 * @param promptTokens     输入 token 数
 * @param completionTokens 输出 token 数
 * @param costMicros       成本（micros，1 元 = 1,000,000）
 * @param latencyMs        总耗时（毫秒）
 * @param fallbackFrom     由哪个供应商降级而来（无则 null）
 * @param cacheHit         是否语义缓存命中
 */
public record ChatResult(String content,
                         String provider,
                         String model,
                         int promptTokens,
                         int completionTokens,
                         long costMicros,
                         long latencyMs,
                         String fallbackFrom,
                         boolean cacheHit) {
}
