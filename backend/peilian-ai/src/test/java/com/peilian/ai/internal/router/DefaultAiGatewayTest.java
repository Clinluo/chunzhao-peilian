package com.peilian.ai.internal.router;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.cost.CostLedger;
import com.peilian.ai.internal.provider.ChatProvider;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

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

    // ---------- W2-02：记账 ----------

    @Test
    void successCallIsRecordedToLedger() {
        AiProperties properties = new AiProperties();
        MockProvider mock = new MockProvider(properties, objectMapper);
        CostLedger ledger = mock(CostLedger.class);
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(mock), ledger);

        ChatCommand command = ChatCommand.of(AiScene.FOLLOWUP, "sys", "hi").withTrace("t-1", 9L);
        ChatResult result = gateway.chat(command);

        assertEquals("mock", result.provider());
        ArgumentCaptor<ChatResult> captor = ArgumentCaptor.forClass(ChatResult.class);
        verify(ledger).record(eq(command), captor.capture());
        assertEquals("mock-chat", captor.getValue().model());
        assertTrue(captor.getValue().latencyMs() >= 0);
    }

    @Test
    void rejectionWhenMockDisabledIsRecordedAsFailure() {
        AiProperties properties = new AiProperties();
        properties.setMockEnabled(false);
        CostLedger ledger = mock(CostLedger.class);
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(), ledger);

        ChatCommand command = ChatCommand.of(AiScene.Q_GEN, "sys", "hi").withTrace("t-2", 9L);
        assertThrows(AiException.class, () -> gateway.chat(command));

        verify(ledger).recordFailure(eq(command), eq(CostLedger.PROVIDER_NONE),
                eq(ErrorCode.AI_UNAVAILABLE), any(Long.class));
    }

    @Test
    void providerFailureIsRecordedAndWrappedAs70001() {
        AiProperties properties = new AiProperties();
        // 网关按名字路由（W1 只有 mock），失败 provider 必须伪装成 mock 才会被选中
        ChatProvider brokenMock = new ChatProvider() {
            @Override
            public String name() {
                return MockProvider.NAME;
            }

            @Override
            public ChatResult chat(ChatCommand command) {
                throw new IllegalStateException("boom");
            }
        };
        CostLedger ledger = mock(CostLedger.class);
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(brokenMock), ledger);

        ChatCommand command = ChatCommand.of(AiScene.REPORT, "sys", "hi").withTrace("t-3", 9L);
        AiException ex = assertThrows(AiException.class, () -> gateway.chat(command));

        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
        assertTrue(ex.getMessage().contains("boom"));
        assertTrue(ex.getCause() instanceof IllegalStateException, "根因应被包装保留");
        verify(ledger).recordFailure(eq(command), eq(MockProvider.NAME),
                eq(ErrorCode.AI_UNAVAILABLE), any(Long.class));
    }

    @Test
    void ledgerExceptionDoesNotBreakCall() {
        AiProperties properties = new AiProperties();
        MockProvider mock = new MockProvider(properties, objectMapper);
        CostLedger ledger = mock(CostLedger.class);
        org.mockito.Mockito.doThrow(new RuntimeException("db down")).when(ledger).record(any(), any());
        DefaultAiGateway gateway = new DefaultAiGateway(properties, List.of(mock), ledger);

        // 记账失败不影响业务调用（CostLedger 内部已兜底，这里双保险验证网关不受影响）
        ChatResult result = gateway.chat(ChatCommand.of(AiScene.FOLLOWUP, "sys", "hi"));

        assertEquals("mock", result.provider());
    }
}
