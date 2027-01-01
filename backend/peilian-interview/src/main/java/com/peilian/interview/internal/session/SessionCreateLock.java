package com.peilian.interview.internal.session;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;

/**
 * 创建会话互斥锁（Redis SETNX，W2-04）。
 *
 * <p>同一用户并发创建面试时先抢锁再查"进行中会话"，把 409 拦截从"检查-后插入"的竞态
 * 收敛为串行：抢不到锁的请求等待持锁方提交，随后必然能看到其 IN_PROGRESS 会话并被 40009 拦截。
 * 锁 TTL 10 秒兜底进程崩溃；等待超时（默认 5 秒）后放行——此时由数据库侧的进行中检查兜底，
 * 不做无限等待。
 */
@Component
public class SessionCreateLock {

    static final String KEY_PREFIX = "lock:interview-create:";
    static final Duration LOCK_TTL = Duration.ofSeconds(10);
    public static final long DEFAULT_WAIT_MS = 5_000;
    private static final long POLL_INTERVAL_MS = 100;

    private final StringRedisTemplate redisTemplate;

    public SessionCreateLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
    }

    /** 尝试立即抢锁。 */
    public boolean tryAcquire(Long userId) {
        Objects.requireNonNull(userId, "userId");
        return Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(KEY_PREFIX + userId, "1", LOCK_TTL));
    }

    /** 抢锁并等待（默认最长 5 秒）。返回 false 表示等待超时（调用方自行兜底）。 */
    public boolean acquireWithWait(Long userId, long waitMs) {
        long deadline = System.currentTimeMillis() + Math.max(0, waitMs);
        while (true) {
            if (tryAcquire(userId)) {
                return true;
            }
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** 释放锁（只删自己的键；TTL 兜底持锁方崩溃）。 */
    public void release(Long userId) {
        redisTemplate.delete(KEY_PREFIX + userId);
    }
}
