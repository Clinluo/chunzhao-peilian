package com.peilian.bootstrap.ai;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.cost.CostLedger;
import com.peilian.ai.internal.prompt.PromptRegistry;
import com.peilian.ai.internal.provider.MockProvider;
import com.peilian.ai.internal.router.DefaultAiGateway;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-02 集成测试（真实 MySQL）：AiGateway Mock 调用记账落库、失败也落库、
 * PromptRegistry 读 prompt_templates（缓存/渲染/缺失变量校验）。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=AiLedgerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class AiLedgerIntegrationTest extends TestcontainersSupport {

    private static final String TRACE_PREFIX = "it-ai-";

    @Autowired
    private AiGateway aiGateway;
    @Autowired
    private CostLedger costLedger;
    @Autowired
    private PromptRegistry promptRegistry;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final String traceId = TRACE_PREFIX + UUID.randomUUID();

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM llm_call_logs WHERE trace_id LIKE ?", TRACE_PREFIX + "%");
        jdbcTemplate.update("DELETE FROM prompt_templates WHERE code LIKE ?", TRACE_PREFIX + "%");
    }

    @Test
    void mockChatWritesLlmCallLogRow() {
        ChatCommand command = ChatCommand.of(AiScene.FOLLOWUP, "system", "你好，请出题")
                .withTrace(traceId, 1001L)
                .withSession(2002L, "test-v1");

        ChatResultLike result = ChatResultLike.of(aiGateway.chat(command));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM llm_call_logs WHERE trace_id = ?", traceId);
        assertEquals("FOLLOWUP", row.get("scene"));
        assertEquals("mock", row.get("provider"));
        assertEquals("mock-chat", row.get("model"));
        assertEquals("test-v1", row.get("prompt_version"));
        assertEquals(1001L, ((Number) row.get("user_id")).longValue());
        assertEquals(2002L, ((Number) row.get("session_id")).longValue());
        assertEquals(1, ((Number) row.get("success")).intValue());
        assertTrue(((Number) row.get("prompt_tokens")).intValue() > 0, "prompt_tokens 应大于 0");
        assertTrue(((Number) row.get("completion_tokens")).intValue() > 0, "completion_tokens 应大于 0");
        assertEquals(0L, ((Number) row.get("cost_micros")).longValue()); // Mock 免费
        assertTrue(((Number) row.get("latency_ms")).intValue() >= 0);
        assertEquals(0, ((Number) row.get("cache_hit")).intValue());
    }

    @Test
    void failedCallIsAlsoRecorded() {
        AiProperties properties = new AiProperties();
        properties.setMockEnabled(false);
        DefaultAiGateway rejecting = new DefaultAiGateway(properties, List.of(), costLedger);

        ChatCommand command = ChatCommand.of(AiScene.Q_GEN, "system", "hi").withTrace(traceId, 1001L);
        AiException ex = assertThrows(AiException.class, () -> rejecting.chat(command));

        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM llm_call_logs WHERE trace_id = ?", traceId);
        assertEquals(0, ((Number) row.get("success")).intValue());
        assertEquals("AI_UNAVAILABLE", row.get("error_code"));
        assertEquals("none", row.get("provider"));
        assertEquals("unknown", row.get("model"));
        assertEquals(0L, ((Number) row.get("cost_micros")).longValue());
        assertEquals("Q_GEN", row.get("scene"));
    }

    @Test
    void dbFailureInLedgerDoesNotBreakChat() {
        // 网关对记账异常有旁路保护：ledger 抛错也不影响业务调用
        CostLedger brokenLedger = org.mockito.Mockito.mock(CostLedger.class);
        org.mockito.Mockito.doThrow(new RuntimeException("simulated db down"))
                .when(brokenLedger).record(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        AiProperties properties = new AiProperties();
        DefaultAiGateway gateway = new DefaultAiGateway(properties,
                List.of(new MockProvider(properties, new com.fasterxml.jackson.databind.ObjectMapper())), brokenLedger);

        ChatCommand command = ChatCommand.of(AiScene.SUMMARY, "", "hi").withTrace(traceId, null);
        var result = gateway.chat(command);

        assertEquals("mock", result.provider());
        // 失败记账仍未被调用（chat 成功），无落库行
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM llm_call_logs WHERE trace_id = ?", Integer.class, traceId));
    }

    @Test
    void promptRegistryReadsActiveTemplateFromDb() {
        String code = TRACE_PREFIX + "qgen";
        // 预热缓存：插入前查一次（当前应为空），保证后续能验证"TTL 内缓存不穿透"
        assertTrue(promptRegistry.findActiveByScene(AiScene.Q_GEN).isEmpty());

        jdbcTemplate.update("""
                INSERT INTO prompt_templates (code, version, scene, content, variables_json, status, activated_at)
                VALUES (?, ?, 'Q_GEN', '岗位：{{position}}，难度：{{difficulty}}', NULL, 'ACTIVE', NOW(3))
                """, code, "it-v1");

        assertTrue(promptRegistry.findActiveByScene(AiScene.Q_GEN).isEmpty(),
                "插入后未 refresh，应仍读旧缓存（空）");

        promptRegistry.refresh();

        assertTrue(promptRegistry.findActiveByScene(AiScene.Q_GEN).isPresent());
        var rendered = promptRegistry.render(AiScene.Q_GEN, Map.of("position", "Java 后端", "difficulty", "HARD"));
        assertEquals(code, rendered.code());
        assertEquals("it-v1", rendered.version());
        assertEquals("岗位：Java 后端，难度：HARD", rendered.content());

        // 缺失变量 → 70003
        var ex = assertThrows(AiException.class,
                () -> promptRegistry.render(AiScene.Q_GEN, Map.of("position", "Java 后端")));
        assertEquals(ErrorCode.AI_OUTPUT_INVALID, ex.errorCode());
    }

    @Test
    void promptRegistryReturnsEmptyBeforeAnyTemplate() {
        // V4 只建表、V7 在 W3 才写种子：Q_GEN 场景当前可能已有其它 IT 插入的模板，
        // 用一个几乎不会重复的 scene 组合验证"无 ACTIVE 时 findActive 为空不抛异常"
        String code = TRACE_PREFIX + "unique-code";
        assertTrue(promptRegistry.findActiveByCode(code).isEmpty());
    }

    /** 避免与 java-record ChatResult 命名冲突的轻量视图。 */
    private record ChatResultLike(String provider, String model) {
        static ChatResultLike of(com.peilian.ai.api.ChatResult r) {
            return new ChatResultLike(r.provider(), r.model());
        }
    }
}
