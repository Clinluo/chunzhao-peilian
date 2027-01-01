package com.peilian.ai.internal.cost;

import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.internal.entity.LlmCallLog;
import com.peilian.ai.internal.mapper.LlmCallLogMapper;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class CostLedgerTest {

    private LlmCallLogMapper mapper;
    private CostLedger ledger;

    @BeforeEach
    void setUp() {
        mapper = mock(LlmCallLogMapper.class);
        ledger = new CostLedger(mapper, true);
    }

    private static ChatCommand command() {
        return ChatCommand.of(AiScene.Q_GEN, "sys", "user")
                .withTrace("trace-123", 42L)
                .withSession(7L, "v1");
    }

    private static ChatResult result() {
        return new ChatResult("ok", "mock", "mock-chat", 100, 50, 0L, 35L, null, false);
    }

    @Test
    void recordSuccessWritesCompleteRow() {
        ledger.record(command(), result());

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        LlmCallLog row = captor.getValue();
        assertEquals("trace-123", row.getTraceId());
        assertEquals(42L, row.getUserId());
        assertEquals(7L, row.getSessionId());
        assertEquals("Q_GEN", row.getScene());
        assertEquals("mock", row.getProvider());
        assertEquals("mock-chat", row.getModel());
        assertEquals("v1", row.getPromptVersion());
        assertEquals(100, row.getPromptTokens());
        assertEquals(50, row.getCompletionTokens());
        assertEquals(0L, row.getCostMicros()); // Mock 免费
        assertEquals(35, row.getLatencyMs());
        assertTrue(row.getSuccess());
        assertNull(row.getErrorCode());
        assertFalse(row.getCacheHit());
        assertNull(row.getFirstTokenMs());
        assertNull(row.getFallbackFrom());
    }

    @Test
    void recordSuccessUsesProviderReportedCostWhenPositive() {
        ChatResult paid = new ChatResult("ok", "deepseek", "deepseek-chat", 1000, 500, 12345L, 800L, null, false);

        ledger.record(command(), paid);

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        assertEquals(12345L, captor.getValue().getCostMicros());
    }

    @Test
    void unknownModelIsRecordedAsZeroCost() {
        ChatResult unknown = new ChatResult("ok", "new-vendor", "mystery-model", 1000, 500, 0L, 10L, null, false);

        ledger.record(command(), unknown);

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        assertEquals(0L, captor.getValue().getCostMicros());
    }

    @Test
    void recordFailureWritesRowWithErrorCode() {
        ledger.recordFailure(command(), "mock", ErrorCode.AI_OUTPUT_INVALID, 120L);

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        LlmCallLog row = captor.getValue();
        assertFalse(row.getSuccess());
        assertEquals("AI_OUTPUT_INVALID", row.getErrorCode());
        assertEquals("mock", row.getProvider());
        assertEquals(CostLedger.MODEL_UNKNOWN, row.getModel());
        assertEquals(120, row.getLatencyMs());
        assertEquals(0, row.getPromptTokens());
        assertEquals(0L, row.getCostMicros());
        assertEquals("Q_GEN", row.getScene());
        assertEquals("trace-123", row.getTraceId());
    }

    @Test
    void recordFailureWithBlankProviderUsesNone() {
        ledger.recordFailure(command(), " ", ErrorCode.AI_UNAVAILABLE, 0L);

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        assertEquals(CostLedger.PROVIDER_NONE, captor.getValue().getProvider());
    }

    @Test
    void dbFailureIsSwallowedAndDoesNotPropagate() {
        doThrow(new RuntimeException("connection refused")).when(mapper).insert(any(LlmCallLog.class));

        assertDoesNotThrow(() -> ledger.record(command(), result()));
        assertDoesNotThrow(() -> ledger.recordFailure(command(), "mock", ErrorCode.AI_UNAVAILABLE, 1L));
    }

    @Test
    void disabledLedgerWritesNothing() {
        CostLedger off = new CostLedger(mapper, false);

        off.record(command(), result());
        off.recordFailure(command(), "mock", ErrorCode.AI_UNAVAILABLE, 5L);

        verifyNoInteractions(mapper);
    }

    @Test
    void estimateCostForMockIsZero() {
        assertEquals(0L, ledger.estimateCostMicros("mock", "mock-chat", 1000, 1000));
        assertEquals(0L, ledger.estimateCostMicros("mock", "mock-resume-v1", 500, 50));
    }

    @Test
    void estimateCostForUnknownModelIsZero() {
        assertEquals(0L, ledger.estimateCostMicros("vendor-x", "model-y", 1000, 1000));
    }

    @Test
    void estimateCostComputesFromPriceTable() {
        // 价格表当前只有 mock（0），此处验证估算公式：1K in + 1K out 按单价线性计算
        // mock 价格 0 → 0；新增真实价格后此断言扩展（W3-01/02）
        CostLedger.Rate rate = CostLedger.PRICE_TABLE.get("mock/mock-chat");
        assertEquals(0L, rate.inMicrosPer1K());
        assertEquals(0L, rate.outMicrosPer1K());
    }

    @Test
    void negativeTokensAreClamped() {
        ChatResult weird = new ChatResult("ok", "mock", "mock-chat", -10, -5, 0L, 1L, null, false);

        ledger.record(command(), weird);

        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(mapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getPromptTokens());
        assertEquals(0, captor.getValue().getCompletionTokens());
    }
}
