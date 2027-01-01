package com.peilian.resume.internal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.idempotency.IdempotencyService;
import com.peilian.common.task.TaskQueue;
import com.peilian.resume.internal.dto.DiagnosisCreateResponse;
import com.peilian.resume.internal.dto.DiagnosisDetailResponse;
import com.peilian.resume.internal.entity.JobTarget;
import com.peilian.resume.internal.entity.Resume;
import com.peilian.resume.internal.entity.ResumeDiagnosis;
import com.peilian.resume.internal.mapper.JobTargetMapper;
import com.peilian.resume.internal.mapper.ResumeDiagnosisMapper;
import com.peilian.resume.internal.mapper.ResumeMapper;
import com.peilian.user.api.QuotaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 简历诊断服务单测（W2-05）：创建主链路、幂等重放、校验 404/409、配额 20029、入队失败补偿。
 */
class ResumeDiagnosisServiceTest {

    private static final Long USER = 100L;
    private static final Long RESUME = 11L;
    private static final Long TARGET = 22L;
    private static final String KEY = "uuid-1234";
    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 8, 10, 0);

    private ResumeDiagnosisMapper diagnosisMapper;
    private ResumeMapper resumeMapper;
    private JobTargetMapper jobTargetMapper;
    private IdempotencyService idempotencyService;
    private QuotaService quotaService;
    private TaskQueue taskQueue;
    private PlatformTransactionManager txManager;
    private ResumeDiagnosisService service;

    @BeforeEach
    void setUp() {
        diagnosisMapper = mock(ResumeDiagnosisMapper.class);
        resumeMapper = mock(ResumeMapper.class);
        jobTargetMapper = mock(JobTargetMapper.class);
        idempotencyService = mock(IdempotencyService.class);
        quotaService = mock(QuotaService.class);
        taskQueue = mock(TaskQueue.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new ResumeDiagnosisService(diagnosisMapper, resumeMapper, jobTargetMapper,
                idempotencyService, quotaService, taskQueue,
                new TransactionTemplate(txManager), new ObjectMapper());

        // 常规桩：幂等无记录、简历/岗位合法且归属本人
        when(idempotencyService.checkReplay(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(idempotencyService.begin(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(resumeMapper.selectById(RESUME)).thenReturn(parsedResume());
        when(jobTargetMapper.selectById(TARGET)).thenReturn(ownedTarget());
        doAnswer(inv -> {
            inv.getArgument(0, ResumeDiagnosis.class).setId(900L);
            return 1;
        }).when(diagnosisMapper).insert(any(ResumeDiagnosis.class));
    }

    @Test
    void createSuccessReturnsPendingAndPublishes() {
        ResumeDiagnosisService.DiagnosisCreateOutcome outcome = service.create(USER, RESUME, TARGET, KEY);
        assertEquals(900L, outcome.response().diagnosisId());
        assertEquals("PENDING", outcome.response().status());
        assertFalse(outcome.replayed());

        ArgumentCaptor<ResumeDiagnosis> captor = ArgumentCaptor.forClass(ResumeDiagnosis.class);
        verify(diagnosisMapper).insert(captor.capture());
        assertEquals("PENDING", captor.getValue().getStatus());
        assertEquals(USER, captor.getValue().getUserId());
        verify(quotaService).tryConsume(USER, com.peilian.user.api.QuotaType.RESUME_DIAG);
        verify(taskQueue).publish(startsWith("stream:resume-diag"), eq(Map.of("diagnosisId", "900")));
        verify(idempotencyService).complete(eq(USER), anyString(), eq(KEY), anyString(), anyString());
    }

    @Test
    void replayReturnsStoredBodyWithoutSideEffects() {
        String stored = "{\"diagnosisId\":777,\"status\":\"PENDING\"}";
        when(idempotencyService.checkReplay(eq(USER), eq(ResumeDiagnosisService.IDEM_SCENE), eq(KEY), anyString()))
                .thenReturn(Optional.of(stored));
        ResumeDiagnosisService.DiagnosisCreateOutcome outcome = service.create(USER, RESUME, TARGET, KEY);
        assertEquals(777L, outcome.response().diagnosisId());
        assertTrue(outcome.replayed());
        verify(diagnosisMapper, never()).insert(any(ResumeDiagnosis.class));
        verify(taskQueue, never()).publish(anyString(), any());
        verify(quotaService, never()).tryConsume(any(), any());
    }

    @Test
    void missingKeyRejected() {
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, " "));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.errorCode());
        BizException ex2 = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, "x".repeat(65)));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex2.errorCode());
    }

    @Test
    void resumeNotFoundOrNotOwnedReturns404() {
        when(resumeMapper.selectById(RESUME)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());

        Resume other = parsedResume();
        other.setUserId(999L);
        when(resumeMapper.selectById(RESUME)).thenReturn(other);
        BizException ex2 = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY));
        assertEquals(ErrorCode.NOT_FOUND, ex2.errorCode());
    }

    @Test
    void resumeNotParsedReturns409() {
        Resume parsing = parsedResume();
        parsing.setParseStatus(Resume.STATUS_PARSING);
        when(resumeMapper.selectById(RESUME)).thenReturn(parsing);
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY));
        assertEquals(ErrorCode.CONFLICT, ex.errorCode());
        verify(quotaService, never()).tryConsume(any(), any());
        verify(diagnosisMapper, never()).insert(any(ResumeDiagnosis.class));
    }

    @Test
    void jobTargetNotFoundOrNotOwnedReturns404() {
        when(jobTargetMapper.selectById(TARGET)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY)).errorCode());

        JobTarget other = ownedTarget();
        other.setUserId(999L);
        when(jobTargetMapper.selectById(TARGET)).thenReturn(other);
        assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY)).errorCode());
    }

    @Test
    void quotaExceededPropagatesAndFailsIdempotency() {
        doThrow(new BizException(ErrorCode.QUOTA_EXCEEDED, "今日配额已用完"))
                .when(quotaService).tryConsume(USER, com.peilian.user.api.QuotaType.RESUME_DIAG);
        BizException ex = assertThrows(BizException.class, () -> service.create(USER, RESUME, TARGET, KEY));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, ex.errorCode());
        verify(diagnosisMapper, never()).insert(any(ResumeDiagnosis.class));
        verify(idempotencyService).fail(USER, ResumeDiagnosisService.IDEM_SCENE, KEY);
    }

    @Test
    void publishFailureMarksFailedAndRefundsQuota() {
        doThrow(new RuntimeException("redis down")).when(taskQueue).publish(anyString(), any());
        ResumeDiagnosisService.DiagnosisCreateOutcome outcome = service.create(USER, RESUME, TARGET, KEY);
        // 客户端仍拿到 202 PENDING（轮询后见 FAILED）
        assertEquals("PENDING", outcome.response().status());
        verify(diagnosisMapper).updateById(argThat(d -> "FAILED".equals(d.getStatus())
                && d.getErrorMsg() != null));
        verify(quotaService).refund(eq(USER), eq(com.peilian.user.api.QuotaType.RESUME_DIAG));
    }

    @Test
    void getReturnsDetailWithParsedResult() {
        ResumeDiagnosis diagnosis = new ResumeDiagnosis();
        diagnosis.setId(900L);
        diagnosis.setUserId(USER);
        diagnosis.setResumeId(RESUME);
        diagnosis.setJobTargetId(TARGET);
        diagnosis.setStatus("SUCCEEDED");
        diagnosis.setScore(72);
        diagnosis.setResultJson("""
                {"schemaVersion":1,"score":72,"matchedSkills":["Java"],"missingSkills":["Redis"],
                 "suggestions":[{"before":"b","after":"a","reason":"r"}],"summary":"s"}""");
        diagnosis.setCreatedAt(NOW);
        diagnosis.setUpdatedAt(NOW);
        when(diagnosisMapper.selectById(900L)).thenReturn(diagnosis);

        DiagnosisDetailResponse detail = service.get(USER, 900L);
        assertEquals("SUCCEEDED", detail.status());
        assertEquals(72, detail.score());
        assertNotNull(detail.result());
        assertEquals(1, detail.result().suggestions().size());
        assertEquals("Java", detail.result().matchedSkills().get(0));
    }

    @Test
    void getOtherUsersDiagnosisReturns404() {
        ResumeDiagnosis diagnosis = new ResumeDiagnosis();
        diagnosis.setId(900L);
        diagnosis.setUserId(999L);
        when(diagnosisMapper.selectById(900L)).thenReturn(diagnosis);
        assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(BizException.class, () -> service.get(USER, 900L)).errorCode());
    }

    @Test
    void getWithCorruptResultJsonStillReturnsDetail() {
        ResumeDiagnosis diagnosis = new ResumeDiagnosis();
        diagnosis.setId(900L);
        diagnosis.setUserId(USER);
        diagnosis.setStatus("SUCCEEDED");
        diagnosis.setScore(50);
        diagnosis.setResultJson("not-a-json");
        when(diagnosisMapper.selectById(900L)).thenReturn(diagnosis);
        DiagnosisDetailResponse detail = service.get(USER, 900L);
        assertEquals(50, detail.score());
        assertNull(detail.result());
        assertTrue(detail.status().equals("SUCCEEDED"));
    }

    // ---------- 桩数据 ----------

    private static Resume parsedResume() {
        Resume resume = new Resume();
        resume.setId(RESUME);
        resume.setUserId(USER);
        resume.setParseStatus(Resume.STATUS_PARSED);
        resume.setParsedJson("{\"schemaVersion\":1}");
        resume.setMaskedText("华南理工 本科 Java 后端方向");
        return resume;
    }

    private static JobTarget ownedTarget() {
        JobTarget target = new JobTarget();
        target.setId(TARGET);
        target.setUserId(USER);
        target.setTitle("Java 后端（校招）");
        target.setJdText("熟悉 MySQL 与 Redis");
        return target;
    }

    private static ResumeDiagnosis argThat(java.util.function.Predicate<ResumeDiagnosis> matcher) {
        return org.mockito.ArgumentMatchers.argThat(matcher::test);
    }
}
