package com.peilian.ai.internal.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockProviderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void resumeParseReturnsSchemaCompliantJson() throws Exception {
        AiProperties properties = new AiProperties();
        MockProvider provider = new MockProvider(properties, objectMapper);

        ChatResult result = provider.chat(ChatCommand.of(AiScene.RESUME_PARSE, "system", "陈伟国\nJava、Spring Boot、MySQL"));

        assertEquals("mock", provider.name());
        assertEquals("mock", result.provider());
        assertEquals("mock-resume-v1", result.model());
        assertFalse(result.cacheHit());
        assertNull(result.fallbackFrom());
        assertEquals(0L, result.costMicros());
        assertTrue(result.promptTokens() > 0);
        assertTrue(result.completionTokens() > 0);
        JsonNode node = objectMapper.readTree(result.content());
        assertEquals(1, node.get("schemaVersion").asInt());
        assertNotNull(node.get("name"));
        assertFalse(node.get("name").asText().isBlank());
        assertTrue(node.get("skills").toString().contains("Java"));
    }

    @Test
    void nonResumeSceneReturnsPlaceholderText() {
        MockProvider provider = new MockProvider(new AiProperties(), objectMapper);

        ChatResult result = provider.chat(ChatCommand.of(AiScene.FOLLOWUP, "system", "你好，请介绍一下项目"));

        assertEquals("mock-chat", result.model());
        assertTrue(result.content().startsWith("Mock 响应（FOLLOWUP）："));
        assertFalse(result.content().isBlank());
    }

    @Test
    void configuredLatencyDelaysResponse() {
        AiProperties properties = new AiProperties();
        properties.setMockLatencyMs(40);
        MockProvider provider = new MockProvider(properties, objectMapper);

        ChatResult result = provider.chat(ChatCommand.of(AiScene.FOLLOWUP, "", "hi"));

        assertTrue(result.latencyMs() >= 30, "latencyMs=" + result.latencyMs());
    }
}
