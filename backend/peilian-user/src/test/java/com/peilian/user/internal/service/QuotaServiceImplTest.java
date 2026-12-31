package com.peilian.user.internal.service;

import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.QuotaSnapshot;
import com.peilian.user.api.QuotaType;
import com.peilian.user.api.QuotaUsage;
import com.peilian.user.internal.config.QuotaProperties;
import com.peilian.user.internal.entity.UserQuota;
import com.peilian.user.internal.mapper.UserQuotaMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaServiceImplTest {

    private static final long UID = 7L;
    private static final LocalDate DATE = LocalDate.of(2026, 12, 31);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 2026-12-31 10:00:00 +08:00 */
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), ZONE);
    private static final String INTERVIEW_KEY = "quota:7:20261231:interview";
    private static final String DIAG_KEY = "quota:7:20261231:resume_diag";

    @Mock
    private UserQuotaMapper quotaMapper;

    @Mock
    private StringRedisTemplate redis;

    private QuotaProperties properties;
    private QuotaServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new QuotaProperties(); // 默认 3 / 5
        service = spy(new QuotaServiceImpl(quotaMapper, redis, properties, FIXED));
    }

    private static UserQuota row(Integer interviewUsed, Integer diagUsed) {
        UserQuota row = new UserQuota();
        row.setUserId(UID);
        row.setUsageDate(DATE);
        row.setInterviewUsed(interviewUsed);
        row.setDiagUsed(diagUsed);
        return row;
    }

    private void stubPrecheck(String key, int limit, Long value) {
        doReturn(value).when(service).precheck(eq(key), eq(limit), anyLong());
    }

    private static BizException assertQuotaExceeded(Runnable action) {
        BizException ex = assertThrows(BizException.class, action::run);
        assertEquals(ErrorCode.QUOTA_EXCEEDED, ex.errorCode());
        assertEquals(ErrorCode.QUOTA_EXCEEDED.defaultMessage(), ex.getMessage());
        return ex;
    }

    // ---------- tryConsume：成功路径 ----------

    @Test
    void tryConsumeFirstTimeCreatesRowAndReturnsRemaining() {
        stubPrecheck(INTERVIEW_KEY, 3, 1L);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class))).thenReturn(0);
        when(quotaMapper.insertIfAbsent(eq(UID), eq(DATE), eq(1), eq(0),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(1);

        QuotaUsage usage = service.tryConsume(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 1, 2), usage);
        verify(quotaMapper).insertIfAbsent(eq(UID), eq(DATE), eq(1), eq(0),
                any(LocalDateTime.class), any(LocalDateTime.class));
        verify(quotaMapper, never()).selectOne(any());
    }

    @Test
    void tryConsumeExistingRowIncrementsAndReturnsUsed() {
        stubPrecheck(INTERVIEW_KEY, 3, 2L);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class))).thenReturn(1);
        when(quotaMapper.selectOne(any())).thenReturn(row(2, 0));

        QuotaUsage usage = service.tryConsume(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 2, 1), usage);
        verify(quotaMapper, never()).insertIfAbsent(any(), any(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void tryConsumeDiagUsesDiagColumnAndLimit() {
        stubPrecheck(DIAG_KEY, 5, 1L);
        when(quotaMapper.consumeDiag(eq(UID), eq(DATE), eq(5), any(LocalDateTime.class))).thenReturn(0);
        when(quotaMapper.insertIfAbsent(eq(UID), eq(DATE), eq(0), eq(1),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(1);

        QuotaUsage usage = service.tryConsume(UID, QuotaType.RESUME_DIAG, DATE);

        assertEquals(new QuotaUsage(QuotaType.RESUME_DIAG, 5, 1, 4), usage);
        verify(quotaMapper).consumeDiag(eq(UID), eq(DATE), eq(5), any(LocalDateTime.class));
        verify(quotaMapper, never()).consumeInterview(any(), any(), anyInt(), any());
    }

    @Test
    void tryConsumeRetriesConditionalUpdateAfterInsertRace() {
        // 并发下别的请求先插入了当日记录：INSERT IGNORE 返回 0，重试条件更新后成功
        stubPrecheck(INTERVIEW_KEY, 3, 2L);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class))).thenReturn(0, 1);
        when(quotaMapper.insertIfAbsent(eq(UID), eq(DATE), eq(1), eq(0),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(0);
        when(quotaMapper.selectOne(any())).thenReturn(row(2, 0));

        QuotaUsage usage = service.tryConsume(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 2, 1), usage);
        verify(quotaMapper, times(2)).consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class));
    }

    // ---------- tryConsume：拒绝/补偿路径 ----------

    @Test
    void tryConsumeRejectedByRedisPrecheckDoesNotTouchDb() {
        stubPrecheck(INTERVIEW_KEY, 3, -1L);

        BizException ex = assertQuotaExceeded(() -> service.tryConsume(UID, QuotaType.INTERVIEW, DATE));

        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals("INTERVIEW", data.get("type"));
        assertEquals(3, data.get("limit"));
        assertEquals(OffsetDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHours(8)), data.get("resetAt"));
        verifyNoInteractions(quotaMapper);
    }

    @Test
    void tryConsumeDbExhaustedClampsRedisAndThrows() {
        stubPrecheck(INTERVIEW_KEY, 3, 3L);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class))).thenReturn(0, 0);
        when(quotaMapper.insertIfAbsent(eq(UID), eq(DATE), eq(1), eq(0),
                any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(0);

        BizException ex = assertQuotaExceeded(() -> service.tryConsume(UID, QuotaType.INTERVIEW, DATE));

        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals("INTERVIEW", data.get("type"));
        assertEquals(3, data.get("limit"));
        assertTrue(data.get("resetAt") instanceof OffsetDateTime);
        verify(service).clamp(eq(INTERVIEW_KEY), eq(3), anyLong());
        verify(quotaMapper, times(2)).consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class));
        verify(quotaMapper, never()).selectOne(any());
    }

    @Test
    void tryConsumeRedisPrecheckRejectsWithDataWithoutDb() {
        // 预检直接拒绝时不再查库，验证不会 clamp/rollback
        stubPrecheck(DIAG_KEY, 5, -1L);

        BizException ex = assertQuotaExceeded(() -> service.tryConsume(UID, QuotaType.RESUME_DIAG, DATE));

        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals("RESUME_DIAG", data.get("type"));
        assertEquals(5, data.get("limit"));
        verify(service, never()).clamp(anyString(), anyInt(), anyLong());
        verify(service, never()).rollback(anyString());
        verifyNoInteractions(quotaMapper);
    }

    @Test
    void tryConsumeDbFailureRollsBackRedisPreIncrement() {
        stubPrecheck(INTERVIEW_KEY, 3, 1L);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class)))
                .thenThrow(new RuntimeException("db down"));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.tryConsume(UID, QuotaType.INTERVIEW, DATE));

        assertEquals("db down", ex.getMessage());
        verify(service).rollback(INTERVIEW_KEY);
        verify(service, never()).clamp(anyString(), anyInt(), anyLong());
    }

    @Test
    void tryConsumeRedisUnavailableFallsBackToDb() {
        stubPrecheck(INTERVIEW_KEY, 3, null);
        when(quotaMapper.consumeInterview(eq(UID), eq(DATE), eq(3), any(LocalDateTime.class))).thenReturn(1);
        when(quotaMapper.selectOne(any())).thenReturn(row(1, 0));

        QuotaUsage usage = service.tryConsume(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 1, 2), usage);
        verify(service, never()).rollback(anyString());
        verify(service, never()).clamp(anyString(), anyInt(), anyLong());
    }

    @Test
    void tryConsumeZeroLimitRejectsWithoutAnyDependency() {
        properties.setInterviewPerDay(0);

        BizException ex = assertQuotaExceeded(() -> service.tryConsume(UID, QuotaType.INTERVIEW, DATE));

        assertEquals(0, ((Map<?, ?>) ex.data()).get("limit"));
        verify(service, never()).precheck(anyString(), anyInt(), anyLong());
        verifyNoInteractions(quotaMapper);
        verifyNoInteractions(redis);
    }

    // ---------- remaining ----------

    @Test
    void remainingReturnsSnapshotFromDbRow() {
        when(quotaMapper.selectOne(any())).thenReturn(row(2, 1));

        QuotaSnapshot snapshot = service.remaining(UID, DATE);

        assertEquals(new QuotaSnapshot(DATE, 3, 2, 1, 5, 1, 4), snapshot);
    }

    @Test
    void remainingWithoutRowReturnsFullQuota() {
        when(quotaMapper.selectOne(any())).thenReturn(null);

        QuotaSnapshot snapshot = service.remaining(UID, DATE);

        assertEquals(new QuotaSnapshot(DATE, 3, 0, 3, 5, 0, 5), snapshot);
    }

    // ---------- refund ----------

    @Test
    void refundDecrementsDbAndRedisCounter() {
        when(quotaMapper.refundInterview(eq(UID), eq(DATE), any(LocalDateTime.class))).thenReturn(1);
        when(quotaMapper.selectOne(any())).thenReturn(row(1, 0));

        QuotaUsage usage = service.refund(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 1, 2), usage);
        verify(service).rollback(INTERVIEW_KEY);
    }

    @Test
    void refundDiagUsesDiagColumnAndRedisKey() {
        when(quotaMapper.refundDiag(eq(UID), eq(DATE), any(LocalDateTime.class))).thenReturn(1);
        when(quotaMapper.selectOne(any())).thenReturn(row(0, 4));

        QuotaUsage usage = service.refund(UID, QuotaType.RESUME_DIAG, DATE);

        assertEquals(new QuotaUsage(QuotaType.RESUME_DIAG, 5, 4, 1), usage);
        verify(service).rollback(DIAG_KEY);
    }

    @Test
    void refundWhenNothingUsedIsNoOpForRedis() {
        when(quotaMapper.refundInterview(eq(UID), eq(DATE), any(LocalDateTime.class))).thenReturn(0);
        when(quotaMapper.selectOne(any())).thenReturn(row(0, 0));

        QuotaUsage usage = service.refund(UID, QuotaType.INTERVIEW, DATE);

        assertEquals(new QuotaUsage(QuotaType.INTERVIEW, 3, 0, 3), usage);
        verify(service, never()).rollback(anyString());
    }
}
