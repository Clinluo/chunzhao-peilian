package com.peilian.user.internal.ratelimit;

import com.peilian.user.api.RateLimitScene;
import com.peilian.user.internal.config.RateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateLimiterTest {

    private static final long UID = 42L;
    private static final String KEY = "rl:interview-create:42";
    /** 2027-01-01T12:00:00Z 对应的毫秒时间戳。 */
    private static final long NOW_MILLIS = 1798804800000L;
    private static final Clock FIXED = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC);

    @Mock
    private StringRedisTemplate redis;

    private RateLimitProperties properties;
    private RateLimiter limiter;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties();
        limiter = new RateLimiter(redis, properties, FIXED);
    }

    @Test
    void allowedIncrementsCounter() {
        when(redis.execute(any(RedisScript.class), anyList(),
                eq(Long.toString(NOW_MILLIS)), eq("60000"), eq("20"), any())).thenReturn(List.of(1L, 7L, 0L));

        RateLimiter.RateLimitResult result = limiter.tryAcquire(UID, RateLimitScene.INTERVIEW_CREATE);

        assertTrue(result.allowed());
        assertEquals(7, result.current());
        assertEquals(20, result.limit());
        assertEquals(0, result.retryAfterSeconds());
        // 键与窗口参数按场景配置组装
        verify(redis).execute(any(RedisScript.class), eq(List.of(KEY)),
                eq(Long.toString(NOW_MILLIS)), eq("60000"), eq("20"), any());
    }

    @Test
    void rejectedCarriesRetryAfterSeconds() {
        when(redis.execute(any(RedisScript.class), anyList(),
                any(), any(), any(), any())).thenReturn(List.of(0L, 20L, 5L));

        RateLimiter.RateLimitResult result = limiter.tryAcquire(UID, RateLimitScene.INTERVIEW_CREATE);

        assertFalse(result.allowed());
        assertEquals(20, result.current());
        assertEquals(20, result.limit());
        assertEquals(5, result.retryAfterSeconds());
    }

    @Test
    void sceneConfigOverridesDefaultThresholds() {
        RateLimitProperties.SceneConfig scene = new RateLimitProperties.SceneConfig();
        scene.setLimit(3);
        scene.setWindowSeconds(2);
        properties.getScenes().put(RateLimitScene.INTERVIEW_CREATE.code(), scene);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 1L, 0L));

        limiter.tryAcquire(UID, RateLimitScene.INTERVIEW_CREATE);

        verify(redis).execute(any(RedisScript.class), eq(List.of(KEY)),
                eq(Long.toString(NOW_MILLIS)), eq("2000"), eq("3"), any());
    }

    @Test
    void zeroLimitMeansUnlimitedWithoutRedis() {
        RateLimitProperties.SceneConfig scene = new RateLimitProperties.SceneConfig();
        scene.setLimit(0);
        properties.getScenes().put(RateLimitScene.DIAGNOSIS_CREATE.code(), scene);

        RateLimiter.RateLimitResult result = limiter.tryAcquire(UID, RateLimitScene.DIAGNOSIS_CREATE);

        assertTrue(result.allowed());
        assertEquals(0, result.limit());
        verifyNoInteractions(redis);
    }

    @Test
    void redisFailureFailsOpen() {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("connection refused"));

        RateLimiter.RateLimitResult result = limiter.tryAcquire(UID, RateLimitScene.INTERVIEW_CREATE);

        // 降级放行，不因限流组件故障阻断业务
        assertTrue(result.allowed());
        assertEquals(-1, result.current());
        assertEquals(20, result.limit());
    }

    @Test
    void malformedScriptResultFailsOpen() {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenReturn(null);

        RateLimiter.RateLimitResult result = limiter.tryAcquire(UID, RateLimitScene.INTERVIEW_CREATE);

        assertTrue(result.allowed());
    }

    @Test
    void redisKeyContainsSceneCodeAndUserId() {
        assertEquals("rl:interview-create:42", RateLimiter.redisKey(42L, RateLimitScene.INTERVIEW_CREATE));
        assertEquals("rl:diagnosis-create:7", RateLimiter.redisKey(7L, RateLimitScene.DIAGNOSIS_CREATE));
        assertEquals("rl:resume-upload:7", RateLimiter.redisKey(7L, RateLimitScene.RESUME_UPLOAD));
    }
}
