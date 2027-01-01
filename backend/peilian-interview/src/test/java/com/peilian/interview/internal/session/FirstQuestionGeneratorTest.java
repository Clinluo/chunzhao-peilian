package com.peilian.interview.internal.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.ai.api.AiGateway;
import com.peilian.ai.api.AiScene;
import com.peilian.ai.api.ChatCommand;
import com.peilian.ai.api.ChatResult;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.entity.Question;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.model.Difficulty;
import com.peilian.interview.internal.retrieve.HybridRetriever;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 首题生成器单测（W2-04）：AI JSON 正常、围栏 JSON、降级、供应商异常、难度空退化、题库空报错。
 */
class FirstQuestionGeneratorTest {

    private HybridRetriever retriever;
    private QuestionMapper questionMapper;
    private AiGateway gateway;
    private FirstQuestionGenerator generator;

    private static final String STEM_1 = "请结合你项目中的缓存使用，谈谈缓存穿透与缓存击穿的区别与应对。";
    private static final String STEM_2 = "MySQL 的可重复读隔离级别下间隙锁解决什么问题？";

    @BeforeEach
    void setUp() {
        retriever = mock(HybridRetriever.class);
        questionMapper = mock(QuestionMapper.class);
        gateway = mock(AiGateway.class);
        generator = new FirstQuestionGenerator(retriever, questionMapper, gateway, new ObjectMapper());

        when(questionMapper.selectById(11L)).thenReturn(questionWithStem(11L, STEM_1));
        when(questionMapper.selectById(12L)).thenReturn(questionWithStem(12L, STEM_2));
    }

    private static Question questionWithStem(long id, String stem) {
        Question q = new Question();
        q.setId(id);
        q.setStem(stem);
        return q;
    }

    private void seedHits(long... ids) {
        List<HybridRetriever.Hit> hits = java.util.Arrays.stream(ids)
                .mapToObj(id -> new HybridRetriever.Hit(id, 0.03, 1, null))
                .toList();
        when(retriever.retrieve(anyString(), any(), anySet(), anyInt())).thenReturn(hits);
    }

    private static ChatResult result(String content) {
        return new ChatResult(content, "mock", "mock-chat", 100, 20, 0L, 5L, null, false);
    }

    @Test
    void aiValidJsonUsesGeneratedContent() {
        seedHits(11L, 12L);
        when(gateway.chat(any(ChatCommand.class))).thenReturn(
                result("{\"question\":\"请介绍一下你项目里为什么选择 Redis 而不是本地缓存？\"}"));

        GeneratedQuestion g = generator.generate(301L, 42L, "Java 后端", "订单系统", "熟悉缓存",
                Difficulty.NORMAL);
        assertFalse(g.degraded());
        assertTrue(g.mock());
        assertEquals("mock", g.provider());
        assertEquals("mock-chat", g.model());
        assertEquals(11L, g.sourceQuestionId());
        assertTrue(g.content().contains("Redis"));

        ArgumentCaptor<ChatCommand> captor = ArgumentCaptor.forClass(ChatCommand.class);
        verify(gateway).chat(captor.capture());
        assertEquals(AiScene.Q_GEN, captor.getValue().scene());
        assertEquals(301L, captor.getValue().sessionId());
        assertEquals(Difficulty.NORMAL.name(), FirstQuestionTestSupport.difficultyOf(captor.getValue().userPrompt()));
    }

    @Test
    void aiJsonWithCodeFenceStillParsed() {
        seedHits(11L);
        when(gateway.chat(any(ChatCommand.class))).thenReturn(
                result("```json\n{\"question\":\"请谈谈 TCP 三次握手为什么不能是两次？\"}\n```"));
        GeneratedQuestion g = generator.generate(1L, 42L, null, null, null, Difficulty.EASY);
        assertFalse(g.degraded());
        assertTrue(g.content().contains("三次握手"));
    }

    @Test
    void unparseableOutputDegradesToTopStem() {
        seedHits(11L, 12L);
        when(gateway.chat(any(ChatCommand.class))).thenReturn(result("Mock 响应（Q_GEN）：请谈谈你的项目。"));

        GeneratedQuestion g = generator.generate(1L, 42L, "Java 后端", null, null, Difficulty.NORMAL);
        assertTrue(g.degraded(), "不可解析输出应降级");
        assertEquals(STEM_1, g.content());
        assertEquals(11L, g.sourceQuestionId());
    }

    @Test
    void blankOrTooShortQuestionDegrades() {
        seedHits(11L);
        when(gateway.chat(any(ChatCommand.class))).thenReturn(result("{\"question\":\"太短\"}"));
        GeneratedQuestion g = generator.generate(1L, 42L, null, null, null, Difficulty.NORMAL);
        assertTrue(g.degraded());

        when(gateway.chat(any(ChatCommand.class))).thenReturn(result("{\"question\":\"\"}"));
        GeneratedQuestion g2 = generator.generate(1L, 42L, null, null, null, Difficulty.NORMAL);
        assertTrue(g2.degraded());
    }

    @Test
    void extractQuestionUnitCases() {
        FirstQuestionGenerator gen = generator;
        assertNull(gen.extractQuestion(null));
        assertNull(gen.extractQuestion("没有 JSON 的回答"));
        assertNull(gen.extractQuestion("{\"answer\":\"字段名不对的输出也降级\"}"));
        assertEquals("这是一个足够长的合法题目内容？", gen.extractQuestion(
                "前置说明 {\"question\":\"这是一个足够长的合法题目内容？\"} 后置说明"));
    }

    @Test
    void aiUnavailablePropagatesWithoutDegrade() {
        seedHits(11L);
        when(gateway.chat(any(ChatCommand.class)))
                .thenThrow(new AiException(ErrorCode.AI_UNAVAILABLE, "供应商不可用"));
        AiException ex = assertThrows(AiException.class, () -> generator.generate(1L, 42L, null, null, null,
                Difficulty.NORMAL));
        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
    }

    @Test
    void emptyDifficultyHitsFallBackToAllQuestions() {
        List<HybridRetriever.Hit> only = List.of(new HybridRetriever.Hit(11L, 0.03, 1, null));
        when(retriever.retrieve(anyString(), any(), anySet(), anyInt()))
                .thenReturn(List.of())          // 第一次：按难度过滤为空
                .thenReturn(only);              // 第二次：全题库
        when(gateway.chat(any(ChatCommand.class))).thenReturn(result("Mock 响应（Q_GEN）"));

        GeneratedQuestion g = generator.generate(1L, 42L, "Java", "jd", "简历", Difficulty.HARD);
        assertTrue(g.degraded());
        verify(retriever, times(2)).retrieve(anyString(), any(), anySet(), anyInt());
    }

    @Test
    void noCandidatesAtAllThrowsSystemError() {
        when(retriever.retrieve(anyString(), any(), anySet(), anyInt())).thenReturn(List.of());
        BizException ex = assertThrows(BizException.class, () -> generator.generate(1L, 42L, null, null, null,
                Difficulty.NORMAL));
        assertEquals(ErrorCode.SYSTEM_ERROR, ex.errorCode());
    }

    @Test
    void missingStemsThrowsSystemError() {
        when(retriever.retrieve(anyString(), any(), anySet(), anyInt()))
                .thenReturn(List.of(new HybridRetriever.Hit(99L, 0.03, 1, null)));
        when(questionMapper.selectById(99L)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> generator.generate(1L, 42L, null, null, null,
                Difficulty.NORMAL));
        assertEquals(ErrorCode.SYSTEM_ERROR, ex.errorCode());
    }

    /** 测试辅助：从 userPrompt 中取出难度段（校验难度确实进入 Prompt）。 */
    static final class FirstQuestionTestSupport {
        static String difficultyOf(String userPrompt) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("【难度】(\\w+)").matcher(userPrompt);
            return m.find() ? m.group(1) : null;
        }
    }
}
