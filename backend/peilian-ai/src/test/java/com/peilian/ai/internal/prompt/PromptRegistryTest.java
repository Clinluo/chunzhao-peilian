package com.peilian.ai.internal.prompt;

import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.internal.config.AiProperties;
import com.peilian.ai.internal.entity.PromptTemplate;
import com.peilian.ai.internal.mapper.PromptTemplateMapper;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PromptRegistryTest {

    private PromptTemplateMapper mapper;
    private PromptRegistry registry;

    @BeforeEach
    void setUp() {
        mapper = mock(PromptTemplateMapper.class);
        registry = new PromptRegistry(mapper, new AiProperties());
    }

    private static PromptTemplate prompt(String code, String scene, String version, String content) {
        PromptTemplate p = new PromptTemplate();
        p.setId(1L);
        p.setCode(code);
        p.setScene(scene);
        p.setVersion(version);
        p.setContent(content);
        p.setStatus(PromptTemplate.STATUS_ACTIVE);
        p.setActivatedAt(LocalDateTime.of(2027, 1, 1, 12, 0));
        return p;
    }

    @Test
    void findActiveBySceneReturnsMappedPrompt() {
        when(mapper.selectOne(any())).thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "出题：{{position}}"));

        Optional<ActivePrompt> found = registry.findActiveByScene(AiScene.Q_GEN);

        assertTrue(found.isPresent());
        assertEquals("q-gen-v1", found.get().code());
        assertEquals("v1", found.get().version());
        assertEquals("出题：{{position}}", found.get().content());
    }

    @Test
    void findActiveBySceneCachesWithinTtl() {
        when(mapper.selectOne(any())).thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "x"));

        registry.findActiveByScene(AiScene.Q_GEN);
        registry.findActiveByScene(AiScene.Q_GEN);
        registry.findActiveByScene(AiScene.Q_GEN);

        // 缓存生效：3 次查询只打 1 次库
        verify(mapper, times(1)).selectOne(any());
        assertEquals(1, registry.cachedKeys());
    }

    @Test
    void refreshForcesReload() {
        when(mapper.selectOne(any())).thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "x"));

        registry.findActiveByScene(AiScene.Q_GEN);
        registry.refresh();
        registry.findActiveByScene(AiScene.Q_GEN);

        verify(mapper, times(2)).selectOne(any());
    }

    @Test
    void findActiveBySceneEmptyWhenNoTemplate() {
        when(mapper.selectOne(any())).thenReturn(null);

        assertTrue(registry.findActiveByScene(AiScene.REPORT).isEmpty());
        assertEquals(1, registry.cachedKeys()); // empty 结果也缓存，避免穿透打库
    }

    @Test
    void findActiveByCodeQueriesByCode() {
        when(mapper.selectOne(any())).thenReturn(prompt("report", "REPORT", "v2", "x"));

        Optional<ActivePrompt> found = registry.findActiveByCode("report");

        assertTrue(found.isPresent());
        assertEquals("v2", found.get().version());
        assertEquals("report", found.get().code());
    }

    @Test
    void renderReplacesAllVariables() {
        when(mapper.selectOne(any()))
                .thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "岗位：{{position}}\n难度：{{difficulty}}\n原样 $1 ${x}"));

        RenderedPrompt rendered = registry.render(AiScene.Q_GEN, Map.of("position", "Java 后端", "difficulty", "HARD"));

        assertEquals("q-gen-v1", rendered.code());
        assertEquals("v1", rendered.version());
        assertEquals("岗位：Java 后端\n难度：HARD\n原样 $1 ${x}", rendered.content());
    }

    @Test
    void renderToleratesExtraVarsAndWhitespaceInBraces() {
        when(mapper.selectOne(any())).thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "{{ position }} only"));

        RenderedPrompt rendered = registry.render(AiScene.Q_GEN, Map.of("position", "Go", "unused", "x"));

        assertEquals("Go only", rendered.content());
    }

    @Test
    void renderThrowsAiOutputInvalid70003WhenVariableMissing() {
        when(mapper.selectOne(any()))
                .thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "岗位：{{position}}，难度：{{difficulty}}"));

        AiException ex = assertThrows(AiException.class,
                () -> registry.render(AiScene.Q_GEN, Map.of("position", "Java")));

        assertEquals(ErrorCode.AI_OUTPUT_INVALID, ex.errorCode());
        assertTrue(ex.getMessage().contains("difficulty"), "错误信息应指出缺失变量：" + ex.getMessage());
    }

    @Test
    void renderThrowsAiOutputInvalid70003WhenVariableNull() {
        when(mapper.selectOne(any())).thenReturn(prompt("q-gen-v1", "Q_GEN", "v1", "岗位：{{position}}"));

        Map<String, Object> vars = new HashMap<>();
        vars.put("position", null);
        AiException ex = assertThrows(AiException.class, () -> registry.render(AiScene.Q_GEN, vars));

        assertEquals(ErrorCode.AI_OUTPUT_INVALID, ex.errorCode());
    }

    @Test
    void renderThrowsAiUnavailable70001WhenNoActiveTemplate() {
        when(mapper.selectOne(any())).thenReturn(null);

        AiException ex = assertThrows(AiException.class,
                () -> registry.render(AiScene.RESUME_DIAG, Map.of("x", "y")));

        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
        assertTrue(ex.getMessage().contains("RESUME_DIAG"));
    }

    @Test
    void renderByCodeUsesCodeLookup() {
        when(mapper.selectOne(any())).thenReturn(prompt("moderation", "MODERATION", "v3", "审核：{{text}}"));

        RenderedPrompt rendered = registry.renderByCode("moderation", Map.of("text", "你好"));

        assertEquals("moderation", rendered.code());
        assertEquals("审核：你好", rendered.content());
    }

    @Test
    void missingVarsAreReportedTogether() {
        when(mapper.selectOne(any()))
                .thenReturn(prompt("report", "REPORT", "v1", "{{a}} {{b}} {{c}}"));

        AiException ex = assertThrows(AiException.class,
                () -> registry.render(AiScene.REPORT, Map.of("a", "1")));

        assertTrue(ex.getMessage().contains("b") && ex.getMessage().contains("c"),
                "应同时报告全部缺失变量：" + ex.getMessage());
    }

    @Test
    void differentScenesUseDifferentCacheEntries() {
        // 第一次查询（Q_GEN）返回模板，第二次查询（FOLLOWUP）返回空
        when(mapper.selectOne(any()))
                .thenReturn(prompt("q", "Q_GEN", "v1", "x"), (PromptTemplate) null);

        assertTrue(registry.findActiveByScene(AiScene.Q_GEN).isPresent());
        assertTrue(registry.findActiveByScene(AiScene.FOLLOWUP).isEmpty());

        // 两个场景两个缓存键，各查一次库
        verify(mapper, times(2)).selectOne(any());
        assertEquals(2, registry.cachedKeys());
    }
}
