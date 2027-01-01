package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.common.ErrorCode;

import java.util.Objects;

/**
 * 本地 Mock 供应商：无 API Key 也能跑通全链路（docs/02 6.7、ADR-0004）。
 * RESUME_PARSE 场景按规则从简历文本抽取结构化档案 JSON（结果确定、可单测），
 * RESUME_DIAG 场景按规则生成结构合规的诊断 JSON（W2-05），其余场景返回占位文本。
 */
public class MockProvider implements ChatProvider {

    public static final String NAME = "mock";

    private final AiProperties properties;
    private final MockResumeParser resumeParser;
    private final MockDiagnosisGenerator diagnosisGenerator;

    public MockProvider(AiProperties properties, ObjectMapper objectMapper) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.resumeParser = new MockResumeParser(Objects.requireNonNull(objectMapper, "objectMapper"));
        this.diagnosisGenerator = new MockDiagnosisGenerator(objectMapper);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ChatResult chat(ChatCommand command) {
        Objects.requireNonNull(command, "command");
        long start = System.nanoTime();
        sleep(properties.getMockLatencyMs());

        String content;
        String model;
        if (command.scene() == AiScene.RESUME_PARSE) {
            content = resumeParser.parse(command.userPrompt());
            model = "mock-resume-v1";
        } else if (command.scene() == AiScene.RESUME_DIAG) {
            content = diagnosisGenerator.diagnose(command.userPrompt());
            model = "mock-diag-v1";
        } else {
            content = "Mock 响应（" + command.scene() + "）：" + abbreviate(command.userPrompt(), 80);
            model = "mock-chat";
        }

        long latencyMs = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
        int promptTokens = estimateTokens(command.systemPrompt()) + estimateTokens(command.userPrompt());
        int completionTokens = estimateTokens(content);
        // Mock 不计费
        return new ChatResult(content, NAME, model, promptTokens, completionTokens, 0L, latencyMs, null, false);
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(ErrorCode.AI_UNAVAILABLE, "Mock 调用被中断", e);
        }
    }

    /** 粗略 token 估算：每 2 个字符记 1 token（仅用于 Mock 用量展示）。 */
    private static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return Math.max(1, (text.length() + 1) / 2);
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
