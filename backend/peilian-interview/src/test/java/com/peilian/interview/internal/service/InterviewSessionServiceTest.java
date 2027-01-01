package com.peilian.interview.internal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.ai.api.AiException;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.dto.CreateOutcome;
import com.peilian.interview.internal.dto.InterviewCreateRequest;
import com.peilian.interview.internal.dto.SessionCreatedResponse;
import com.peilian.interview.internal.entity.InterviewSession;
import com.peilian.interview.internal.entity.InterviewTurn;
import com.peilian.interview.internal.idempotency.IdempotencyService;
import com.peilian.interview.internal.mapper.InterviewSessionMapper;
import com.peilian.interview.internal.mapper.InterviewTurnMapper;
import com.peilian.interview.internal.model.Difficulty;
import com.peilian.interview.internal.model.InterviewStatus;
import com.peilian.interview.internal.session.FirstQuestionGenerator;
import com.peilian.interview.internal.session.GeneratedQuestion;
import com.peilian.interview.internal.session.SessionCreateLock;
import com.peilian.interview.internal.session.SessionStateMachine;
import com.peilian.resume.api.JobTargetQueryService;
import com.peilian.resume.api.JobTargetView;
import com.peilian.resume.api.ResumeProfile;
import com.peilian.resume.api.ResumeQueryService;
import com.peilian.user.api.QuotaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 面试会话服务单测（W2-04）：创建主链路、幂等重放/复用、40009 拦截、简历校验、AI 失败回滚路径。
 */
class InterviewSessionServiceTest {

    private static final Long USER = 100L;
    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 8, 10, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private InterviewSessionMapper sessionMapper;
    private InterviewTurnMapper turnMapper;
    private SessionStateMachine stateMachine;
    private ResumeQueryService resumeQueryService;
    private JobTargetQueryService jobTargetQueryService;
    private QuotaService quotaService;
    private FirstQuestionGenerator generator;
    private IdempotencyService idempotencyService;
    private SessionCreateLock createLock;
    private PlatformTransactionManager txManager;
    private InterviewSessionService service;
    private ObjectMapper objectMapper;

    private static final InterviewCreateRequest REQUEST =
            new InterviewCreateRequest(11L, 22L, "NORMAL", "字节跳动");

    @BeforeEach
    void setUp() {
        sessionMapper = mock(InterviewSessionMapper.class);
        turnMapper = mock(InterviewTurnMapper.class);
        stateMachine = mock(SessionStateMachine.class);
        resumeQueryService = mock(ResumeQueryService.class);
        jobTargetQueryService = mock(JobTargetQueryService.class);
        quotaService = mock(QuotaService.class);
        generator = mock(FirstQuestionGenerator.class);
        idempotencyService = mock(IdempotencyService.class);
        createLock = mock(SessionCreateLock.class);
        txManager = mock(PlatformTransactionManager.class);
        objectMapper = new ObjectMapper();

        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new InterviewSessionService(sessionMapper, turnMapper, stateMachine,
                resumeQueryService, jobTargetQueryService, quotaService, generator,
                idempotencyService, createLock, objectMapper,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE), new TransactionTemplate(txManager));

        // 常规桩：幂等无记录、锁可获取、校验通过、生成成功
        when(idempotencyService.checkReplay(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(idempotencyService.begin(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(createLock.acquireWithWait(anyLong(), anyLong())).thenReturn(true);
        when(resumeQueryService.getProfile(USER, 11L)).thenReturn(new ResumeProfile(11L, "李雷.pdf",
                "PARSED", "{}", "华南理工 本科 Java 后端方向"));
        when(jobTargetQueryService.getOwned(USER, 22L)).thenReturn(new JobTargetView(22L, "Java 后端（校招）",
                "负责订单系统的开发与优化，熟悉 MySQL 与 Redis"));
        when(sessionMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            inv.getArgument(0, InterviewSession.class).setId(500L);
            return 1;
        }).when(sessionMapper).insert(any(InterviewSession.class));
        doAnswer(inv -> {
            inv.getArgument(0, InterviewTurn.class).setId(600L);
            return 1;
        }).when(turnMapper).insert(any(InterviewTurn.class));
        when(generator.generate(eq(500L), anyLong(), anyString(), anyString(), anyString(), eq(Difficulty.NORMAL)))
                .thenReturn(new GeneratedQuestion(11L, "请介绍你项目中缓存一致性是如何保证的？",
                        false, true, "mock", "mock-chat", 5));
        when(stateMachine.transit(eq(500L), eq(InterviewStatus.CREATED),
                eq(InterviewStatus.IN_PROGRESS), eq(0), any())).thenReturn(new InterviewSession());
    }

    @Test
    void createHappyPath() {
        CreateOutcome outcome = service.create(USER, REQUEST, "key-1");

        assertFalse(outcome.replayed());
        SessionCreatedResponse response = outcome.response();
        assertEquals(500L, response.sessionId());
        assertEquals("IN_PROGRESS", response.status());
        assertEquals(8, response.questionCount());
        assertNotNull(response.firstTurn());
        assertEquals(600L, response.firstTurn().id());
        assertEquals(1, response.firstTurn().seq());
        assertEquals("QUESTION", response.firstTurn().type());
        assertFalse(response.firstTurn().degraded());
        assertEquals(11L, response.firstTurn().questionId());

        // 顺序：扣配额在生成之前；事务提交后写幂等记录；锁释放
        InOrder order = inOrder(quotaService, generator, idempotencyService, createLock);
        order.verify(quotaService).tryConsume(USER, com.peilian.user.api.QuotaType.INTERVIEW);
        order.verify(generator).generate(eq(500L), anyLong(), anyString(), anyString(), anyString(), eq(Difficulty.NORMAL));
        order.verify(idempotencyService).complete(eq(USER), eq("interview-create"), eq("key-1"),
                anyString(), anyString());
        order.verify(createLock).release(USER);

        // 会话插入为 CREATED
        org.mockito.ArgumentCaptor<InterviewSession> sessionCaptor =
                org.mockito.ArgumentCaptor.forClass(InterviewSession.class);
        verify(sessionMapper).insert(sessionCaptor.capture());
        assertEquals("CREATED", sessionCaptor.getValue().getStatus());
        assertEquals(0, sessionCaptor.getValue().getVersion());
        assertEquals("字节跳动", sessionCaptor.getValue().getCompany());

        org.mockito.ArgumentCaptor<InterviewTurn> turnCaptor =
                org.mockito.ArgumentCaptor.forClass(InterviewTurn.class);
        verify(turnMapper).insert(turnCaptor.capture());
        assertEquals(1, turnCaptor.getValue().getSeq());
        assertEquals("READY", turnCaptor.getValue().getStatus());
        assertTrue(turnCaptor.getValue().getMetaJson().contains("\"degraded\":false"));
    }

    @Test
    void replayFromCheckSkipsBusiness() throws Exception {
        String body = objectMapper.writeValueAsString(new com.peilian.interview.internal.dto.SessionCreatedResponse(
                500L, "IN_PROGRESS", 8,
                new com.peilian.interview.internal.dto.FirstTurnResponse(600L, 1, "QUESTION", "题", 11L, true)));
        when(idempotencyService.checkReplay(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(body));

        CreateOutcome outcome = service.create(USER, REQUEST, "key-1");
        assertTrue(outcome.replayed());
        assertEquals(500L, outcome.response().sessionId());
        assertTrue(outcome.response().firstTurn().degraded());
        verify(sessionMapper, never()).insert(any(InterviewSession.class));
        verify(createLock, never()).acquireWithWait(anyLong(), anyLong());
        verify(generator, never()).generate(anyLong(), anyLong(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void replayFromBeginWhenPeerCompleted() throws Exception {
        String body = objectMapper.writeValueAsString(new com.peilian.interview.internal.dto.SessionCreatedResponse(
                501L, "IN_PROGRESS", 8, null));
        when(idempotencyService.begin(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(body));
        CreateOutcome outcome = service.create(USER, REQUEST, "key-1");
        assertTrue(outcome.replayed());
        assertEquals(501L, outcome.response().sessionId());
        verify(sessionMapper, never()).insert(any(InterviewSession.class));
    }

    @Test
    void sameKeyDifferentBodyThrowsReused() {
        when(idempotencyService.checkReplay(anyLong(), anyString(), anyString(), anyString()))
                .thenThrow(new BizException(ErrorCode.IDEMPOTENCY_KEY_REUSED, "幂等键已被不同请求使用"));
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, ex.errorCode());
        verify(sessionMapper, never()).insert(any(InterviewSession.class));
    }

    @Test
    void activeSessionBlockedWithExistingId() {
        InterviewSession active = new InterviewSession();
        active.setId(777L);
        active.setUserId(USER);
        active.setStatus("IN_PROGRESS");
        when(sessionMapper.selectOne(any())).thenReturn(active);

        BizException ex = assertThrows(BizException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS, ex.errorCode());
        assertEquals(40009, ex.errorCode().code());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.data();
        assertEquals(777L, data.get("existingSessionId"));
        verify(quotaService, never()).tryConsume(anyLong(), any());
        verify(turnMapper, never()).insert(any(InterviewTurn.class));
        verify(idempotencyService).fail(eq(USER), eq("interview-create"), eq("key-1"));
        verify(createLock).release(USER);
    }

    @Test
    void reportGeneratingAlsoBlocks() {
        InterviewSession active = new InterviewSession();
        active.setId(778L);
        active.setStatus("REPORT_GENERATING");
        when(sessionMapper.selectOne(any())).thenReturn(active);
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS, ex.errorCode());
    }

    @Test
    void resumeNotParsedRejected() {
        when(resumeQueryService.getProfile(USER, 11L)).thenReturn(new ResumeProfile(11L, "a.pdf",
                "PENDING", null, null));
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        verify(quotaService, never()).tryConsume(anyLong(), any());
        verify(sessionMapper, never()).insert(any(InterviewSession.class));
        verify(idempotencyService).fail(eq(USER), eq("interview-create"), eq("key-1"));
    }

    @Test
    void resumeNotOwnedPropagates404() {
        when(resumeQueryService.getProfile(USER, 11L))
                .thenThrow(new BizException(ErrorCode.NOT_FOUND, "简历不存在"));
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
        verify(sessionMapper, never()).insert(any(InterviewSession.class));
    }

    @Test
    void aiFailureThrowsAndFailsIdempotency() {
        when(generator.generate(eq(500L), anyLong(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new AiException(ErrorCode.AI_UNAVAILABLE, "供应商不可用"));
        AiException ex = assertThrows(AiException.class, () -> service.create(USER, REQUEST, "key-1"));
        assertEquals(ErrorCode.AI_UNAVAILABLE, ex.errorCode());
        verify(stateMachine, never()).transit(anyLong(), any(), any(), anyInt(), any());
        verify(idempotencyService).fail(eq(USER), eq("interview-create"), eq("key-1"));
        verify(idempotencyService, never()).complete(anyLong(), anyString(), anyString(), anyString(), anyString());
        verify(createLock).release(USER);
    }

    @Test
    void invalidDifficultyRejectedBeforeQuota() {
        InterviewCreateRequest bad = new InterviewCreateRequest(11L, 22L, "IMPOSSIBLE", null);
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, bad, "key-1"));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        verify(quotaService, never()).tryConsume(anyLong(), any());
        verify(generator, never()).generate(anyLong(), anyLong(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void nullDifficultyDefaultsToNormal() {
        InterviewCreateRequest noDiff = new InterviewCreateRequest(11L, 22L, null, null);
        when(generator.generate(eq(500L), anyLong(), anyString(), anyString(), anyString(), eq(Difficulty.NORMAL)))
                .thenReturn(new GeneratedQuestion(11L, "请介绍你项目中缓存一致性是如何保证的？",
                        false, true, "mock", "mock-chat", 5));
        CreateOutcome outcome = service.create(USER, noDiff, "key-1");
        assertEquals(500L, outcome.response().sessionId());
        org.mockito.ArgumentCaptor<InterviewSession> captor =
                org.mockito.ArgumentCaptor.forClass(InterviewSession.class);
        verify(sessionMapper).insert(captor.capture());
        assertEquals("NORMAL", captor.getValue().getDifficulty());
    }

    @Test
    void companyTooLongRejected() {
        InterviewCreateRequest longCompany =
                new InterviewCreateRequest(11L, 22L, "NORMAL", "字".repeat(65));
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, longCompany, "key-1"));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
    }

    @Test
    void lockWaitTimeoutStillProceeds() {
        when(createLock.acquireWithWait(eq(USER), anyLong())).thenReturn(false);
        CreateOutcome outcome = service.create(USER, REQUEST, "key-1");
        assertEquals(500L, outcome.response().sessionId(), "锁等待超时放行后由业务检查兜底");
        verify(createLock).release(USER);
    }

    @Test
    void idempotencyKeyRequired() {
        assertThrows(BizException.class, () -> service.create(USER, REQUEST, null));
        assertThrows(BizException.class, () -> service.create(USER, REQUEST, "  "));
        assertThrows(BizException.class, () -> service.create(USER, REQUEST, "k".repeat(65)));
        verify(idempotencyService, never()).checkReplay(anyLong(), anyString(), anyString(), anyString());
        verify(idempotencyService, never()).begin(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void aiFailureInsideTransactionTriggersRollback() {
        // 事务管理器收到 rollback（AI 抛异常时 TransactionTemplate 回滚）
        when(generator.generate(eq(500L), anyLong(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("boom"));
        assertThrows(RuntimeException.class, () -> service.create(USER, REQUEST, "key-1"));
        verify(txManager).rollback(any());
    }
}
