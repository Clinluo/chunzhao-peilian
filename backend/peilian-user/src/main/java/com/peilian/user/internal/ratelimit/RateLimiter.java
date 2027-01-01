package com.peilian.user.internal.ratelimit;

import com.peilian.user.api.RateLimitScene;
import com.peilian.user.internal.config.RateLimitProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * Redis 滑动窗口限流器（W2-06，docs/04 第 4 节、docs/05 W2-06）。
 *
 * <p>用 ZSET 实现：成员为纳秒级时间戳保证唯一，score 为毫秒时间戳。每次请求（Lua 原子执行）：
 * <ol>
 *   <li>先移除窗口外的旧记录（{@code ZREMRANGEBYSCORE 0, now-window}）；</li>
 *   <li>窗口内计数 {@code ZCARD} 已达上限 → 拒绝，并按窗口内最早记录估算
 *       {@code Retry-After = oldest + window - now}（向上取整到秒）；</li>
 *   <li>未达上限 → {@code ZADD} 本次记录并 {@code PEXPIRE window}（惰性清理，无过期任务）。</li>
 * </ol>
 * Redis 异常时降级放行（fail-open），不因限流组件故障阻断业务；拒绝时不写入记录，
 * 重试不算数。窗口内计数与是否允许由 Lua 保证原子，并发下不会超发。
 */
@Service
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    static final String KEY_PREFIX = "rl:";

    /**
     * ARGV: 1=nowMillis, 2=windowMillis, 3=limit, 4=member(纳秒时间戳保证唯一)。
     * 返回 [allowed(1/0), current, retryAfterSeconds]。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = new DefaultRedisScript<>("""
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - window)
            local current = redis.call('ZCARD', KEYS[1])
            if current >= limit then
                local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
                local retryAfter = window
                if oldest[2] ~= nil then
                    retryAfter = math.max(1, math.ceil((tonumber(oldest[2]) + window - now) / 1000))
                end
                return {0, current, retryAfter}
            end
            redis.call('ZADD', KEYS[1], now, ARGV[4])
            redis.call('PEXPIRE', KEYS[1], window)
            return {1, current + 1, 0}
            """, List.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final Clock clock;

    @Autowired
    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this(redis, properties, Clock.systemUTC());
    }

    RateLimiter(StringRedisTemplate redis, RateLimitProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 尝试为用户在指定场景占用一次请求额度。
     *
     * @return 判定结果；Redis 异常时返回放行结果（current=-1 表示未知）
     */
    public RateLimitResult tryAcquire(Long userId, RateLimitScene scene) {
        int limit = properties.limitOf(scene);
        if (limit <= 0) {
            return RateLimitResult.allowed(-1, limit);
        }
        long windowMillis = properties.windowSecondsOf(scene) * 1000L;
        String key = redisKey(userId, scene);
        long now = clock.millis();
        String member = Long.toString(System.nanoTime());
        try {
            @SuppressWarnings("unchecked")
            List<Long> result = (List<Long>) redis.execute(SLIDING_WINDOW_SCRIPT, List.of(key),
                    Long.toString(now), Long.toString(windowMillis),
                    Integer.toString(limit), member);
            if (result == null || result.size() < 3) {
                log.warn("限流脚本返回异常，降级放行 key={} result={}", key, result);
                return RateLimitResult.allowed(-1, limit);
            }
            long current = result.get(1);
            if (result.get(0) == 1L) {
                return RateLimitResult.allowed(current, limit);
            }
            return RateLimitResult.rejected(current, limit, Math.max(1, result.get(2)));
        } catch (RuntimeException e) {
            log.warn("限流 Redis 异常，降级放行 key={} err={}", key, e.toString());
            return RateLimitResult.allowed(-1, limit);
        }
    }

    static String redisKey(Long userId, RateLimitScene scene) {
        return KEY_PREFIX + scene.code() + ":" + userId;
    }

    /**
     * 单次判定结果。
     *
     * @param allowed          是否放行
     * @param current          判定后的窗口内计数（fail-open 时 -1 表示未知）
     * @param limit            当前生效的次数上限
     * @param retryAfterSeconds 拒绝时建议的重试等待秒数（&ge;1）；放行时为 0
     */
    public record RateLimitResult(boolean allowed, long current, long limit, long retryAfterSeconds) {

        static RateLimitResult allowed(long current, long limit) {
            return new RateLimitResult(true, current, limit, 0);
        }

        static RateLimitResult rejected(long current, long limit, long retryAfterSeconds) {
            return new RateLimitResult(false, current, limit, retryAfterSeconds);
        }
    }
}
