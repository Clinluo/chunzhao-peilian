package com.peilian.ai.api;

import java.util.Objects;

/**
 * 一次同步对话调用命令（docs/06 第 3 节）。
 * systemPrompt 放指令与输出格式约束；userPrompt 放用户内容（简历文本、回答、JD 等），二者隔离降低 Prompt 注入风险。
 *
 * @param scene        调用场景
 * @param systemPrompt 系统提示词
 * @param userPrompt   用户内容
 * @param temperature  采样温度（null 用场景默认）
 * @param maxTokens    最大输出 token（null 用场景默认）
 * @param traceId      链路 ID（可空，记账用）
 * @param userId       触发用户（可空，系统任务/记账用）
 */
public record ChatCommand(AiScene scene,
                          String systemPrompt,
                          String userPrompt,
                          Double temperature,
                          Integer maxTokens,
                          String traceId,
                          Long userId) {

    public ChatCommand {
        Objects.requireNonNull(scene, "scene");
        Objects.requireNonNull(userPrompt, "userPrompt");
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
    }

    public static ChatCommand of(AiScene scene, String systemPrompt, String userPrompt) {
        return new ChatCommand(scene, systemPrompt, userPrompt, null, null, null, null);
    }

    public ChatCommand withTrace(String traceId, Long userId) {
        return new ChatCommand(scene, systemPrompt, userPrompt, temperature, maxTokens, traceId, userId);
    }
}
