package com.peilian.interview.internal.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 幂等键服务单测（W2-04）：重放、同 key 不同请求体 409、占位与并发等待、完成/失败写回。
 * 等待上限调到 300ms 加速单测。
 */
class IdempotencyServiceTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private IdempotencyService service;

    private static final Long USER = 42L;
    private static final String SCENE = "interview-create";
    private static final String KEY = "uuid-1234";
    private static final String HASH = "hash-abc";
    private static final String BODY = "{\"sessionId\":500}";

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        service = new IdempotencyService(redisTemplate, new ObjectMapper());
        IdempotencyService.waitMs = 300;
    }

    @AfterEach
    void tearDown() {
        IdempotencyService.waitMs = 5_000;
    }

    private String redisKey() {
        return IdempotencyService.redisKey(USER, SCENE, KEY);
    }

    private String entry(String hash, String state, String body) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(new IdempotencyService.Entry(hash, state, body));
    }

    @Test
    void checkReplayEmptyWhenAbsent() {
        when(valueOps.get(redisKey())).thenReturn(null);
        assertEquals(Optional.empty(), service.checkReplay(USER, SCENE, KEY, HASH));
    }

    @Test
    void checkReplayReturnsBodyWhenDoneAndHashMatches() throws Exception {
        when(valueOps.get(redisKey())).thenReturn(entry(HASH, IdempotencyService.STATE_DONE, BODY));
        assertEquals(Optional.of(BODY), service.checkReplay(USER, SCENE, KEY, HASH));
    }

    @Test
    void checkReplayThrowsReusedWhenHashDiffers() throws Exception {
        when(valueOps.get(redisKey())).thenReturn(entry("other-hash", IdempotencyService.STATE_DONE, BODY));
        BizException ex = assertThrows(BizException.class, () -> service.checkReplay(USER, SCENE, KEY, HASH));
        assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, ex.errorCode());
        assertEquals(10009, ex.errorCode().code());
        assertEquals(409, ex.errorCode().httpStatus());
    }

    @Test
    void checkReplayProcessingReturnsEmpty() throws Exception {
        when(valueOps.get(redisKey())).thenReturn(entry(HASH, IdempotencyService.STATE_PROCESSING, null));
        assertEquals(Optional.empty(), service.checkReplay(USER, SCENE, KEY, HASH));
    }

    @Test
    void checkReplayCorruptEntryTreatedAsAbsent() {
        when(valueOps.get(redisKey())).thenReturn("not-a-json");
        assertEquals(Optional.empty(), service.checkReplay(USER, SCENE, KEY, HASH));
    }

    @Test
    void beginAcquiresWithSetNxAndTtl() throws Exception {
        when(valueOps.setIfAbsent(eq(redisKey()), anyString(), any(Duration.class))).thenReturn(true);
        assertEquals(Optional.empty(), service.begin(USER, SCENE, KEY, HASH));
        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(valueOps).setIfAbsent(eq(redisKey()), stored.capture(), ttl.capture());
        assertEquals(Duration.ofSeconds(600), ttl.getValue());
        IdempotencyService.Entry e = new ObjectMapper().readValue(stored.getValue(),
                IdempotencyService.Entry.class);
        assertEquals(HASH, e.requestHash());
        assertEquals(IdempotencyService.STATE_PROCESSING, e.state());
    }

    @Test
    void beginReplaysWhenPeerCompletes() throws Exception {
        when(valueOps.setIfAbsent(eq(redisKey()), anyString(), any(Duration.class))).thenReturn(false);
        when(valueOps.get(redisKey()))
                .thenReturn(entry(HASH, IdempotencyService.STATE_PROCESSING, null))
                .thenReturn(entry(HASH, IdempotencyService.STATE_DONE, BODY));
        assertEquals(Optional.of(BODY), service.begin(USER, SCENE, KEY, HASH));
    }

    @Test
    void beginThrowsReusedWhenPeerHashDiffers() throws Exception {
        when(valueOps.setIfAbsent(eq(redisKey()), anyString(), any(Duration.class))).thenReturn(false);
        when(valueOps.get(redisKey())).thenReturn(entry("other", IdempotencyService.STATE_DONE, BODY));
        BizException ex = assertThrows(BizException.class, () -> service.begin(USER, SCENE, KEY, HASH));
        assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, ex.errorCode());
    }

    @Test
    void beginThrowsConflictOnTimeout() throws Exception {
        when(valueOps.setIfAbsent(eq(redisKey()), anyString(), any(Duration.class))).thenReturn(false);
        when(valueOps.get(redisKey())).thenReturn(entry(HASH, IdempotencyService.STATE_PROCESSING, null));
        BizException ex = assertThrows(BizException.class, () -> service.begin(USER, SCENE, KEY, HASH));
        assertEquals(ErrorCode.CONFLICT, ex.errorCode());
    }

    @Test
    void beginRetriesAcquireWhenEntryDeleted() throws Exception {
        when(valueOps.setIfAbsent(eq(redisKey()), anyString(), any(Duration.class)))
                .thenReturn(false)   // 第一次：别人占位
                .thenReturn(true);   // 对方失败删除后：抢到
        when(valueOps.get(redisKey())).thenReturn(null);
        assertEquals(Optional.empty(), service.begin(USER, SCENE, KEY, HASH));
        verify(valueOps, org.mockito.Mockito.times(2)).setIfAbsent(eq(redisKey()), anyString(),
                any(Duration.class));
    }

    @Test
    void completeWritesDoneBody() throws Exception {
        service.complete(USER, SCENE, KEY, HASH, BODY);
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq(redisKey()), stored.capture(), eq(Duration.ofSeconds(600)));
        IdempotencyService.Entry e = new ObjectMapper().readValue(stored.getValue(),
                IdempotencyService.Entry.class);
        assertEquals(IdempotencyService.STATE_DONE, e.state());
        assertEquals(BODY, e.body());
        assertEquals(HASH, e.requestHash());
    }

    @Test
    void failDeletesKey() {
        service.fail(USER, SCENE, KEY);
        verify(redisTemplate).delete(redisKey());
    }

    @Test
    void keyFormatContainsUserSceneAndKey() {
        assertEquals("idem:42:interview-create:uuid-1234", IdempotencyService.redisKey(USER, SCENE, KEY));
        assertTrue(IdempotencyService.redisKey(1L, "s", "k").startsWith("idem:1:s:k"));
    }
}
