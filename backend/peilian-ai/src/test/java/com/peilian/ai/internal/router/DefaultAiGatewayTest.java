package com.peilian.ai.internal.router;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DefaultAiGatewayTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void enabledDelegatesToMockProvider() {
        AiProperties properties = new AiProperties();
        MockProvider mock = new MockProvider(properties, objectMapper);
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(mock));

        ChatResult result = gateway.chat(ChatCommand.of(AiScene.RESUME_PARSE, "sys", "王五\nJava、Redis"));

        assertEquals("mock", result.provider());
        assertEquals("mock-resume-v1", result.model());
    }

    @Test
    void disabledThrowsAiUnavailable70001() {
        AiProperties properties = new AiProperties();
        properties.setMockEnabled(false);
        MockProvider mock = new MockProvider(properties, objectMapper);
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(mock));

        AiException ex = assertThrows(AiException.class,
                () -> gateway.chat(ChatCommand.of(AiScene.RESUME_PARSE, "sys", "text")));

        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
        assertEquals(70001, ex.errorCode().code());
        assertEquals(503, ex.errorCode().httpStatus());
    }

    @Test
    void missingMockProviderThrowsAiUnavailable() {
        AiProperties properties = new AiProperties();
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of());

        AiException ex = assertThrows(AiException.class,
                () -> gateway.chat(ChatCommand.of(AiScene.FOLLOWUP, "sys", "text")));

        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
    }
}
