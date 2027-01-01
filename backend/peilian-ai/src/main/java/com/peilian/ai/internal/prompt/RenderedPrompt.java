package com.peilian.ai.internal.prompt;

/**
 * 渲染后的 Prompt（{{var}} 已替换完毕，可直接拼进 ChatCommand）。
 *
 * @param code    来源模板编码
 * @param version 来源模板版本（调用方应写入 ChatCommand.promptVersion 供记账）
 * @param content 渲染后的正文
 */
public record RenderedPrompt(String code,
                             String version,
                             String content) {
}
