package com.peilian.bootstrap.ratelimit;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.user.api.RateLimitScene;
import com.peilian.user.internal.ratelimit.RateLimiter;
import com.peilian.user.internal.ratelimit.RateLimiter.RateLimitResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-06 集成测试（真实 Redis）：滑动窗口 Lua 脚本的窗口内拒绝、Retry-After 估算、
 * 窗口滑出后恢复、用户隔离与并发不超发。
 *
 * <p>窗口参数用 {@code @DynamicPropertySource} 压缩为 2 秒，避免真实 60 秒窗口拖慢测试。
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=RateLimitIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class RateLimitIntegrationTest extends TestcontainersSupport {

    @Autowired
    private RateLimiter rateLimiter;
    @Autowired
    private StringRedisTemplate redisTemplate;

    /** 测试专用 userId（随机，避免污染真实用户键）。 */
    private long userId = 9_201_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);

    @DynamicPropertySource
    static void rateLimitProps(DynamicPropertyRegistry registry) {
        // interview-create：limit=3 / window=2s，供窗口行为用例使用
        registry.add("peilian.rate-limit.scenes.interview-create.limit", () -> 3);
        registry.add("peilian.rate-limit.scenes.interview-create.window-seconds", () -> 2);
        // diagnosis-create：20 次 / 60 秒（docs/05 验收口径），验证默认阈值下第 21 次被拒
    }

    @AfterEach
    void tearDown() {
        Set<String> keys = redisTemplate.keys("rl:*:" + userId);
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    private void clearWindow() {
        Set<String> keys = redisTemplate.keys("rl:*:" + userId);
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    // ---------- 用例 ----------

    @Test
    void rejectsWithinWindowAndRecoversAfterSlidingOut() throws Exception {
        clearWindow();
        // 窗口内 3 次放行，第 4 次拒绝
        for (int i = 1; i <= 3; i++) {
            RateLimitResult result = rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE);
            assertTrue(result.allowed(), "第 " + i + " 次应放行");
            assertEquals(i, result.current());
        }
        RateLimitResult rejected = rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE);
        assertFalse(rejected.allowed());
        assertEquals(3, rejected.current());
        assertEquals(3, rejected.limit());
        assertTrue(rejected.retryAfterSeconds() >= 1 && rejected.retryAfterSeconds() <= 2,
                "Retry-After 应落在窗口剩余时间内，实际 " + rejected.retryAfterSeconds());
        // 拒绝不写入记录：连续再拒 current 不涨
        RateLimitResult rejectedAgain = rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE);
        assertFalse(rejectedAgain.allowed());
        assertEquals(3, rejectedAgain.current());

        // 窗口滑出（window=2s）后恢复放行
        Thread.sleep(2100);
        RateLimitResult recovered = rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE);
        assertTrue(recovered.allowed());
        assertEquals(1, recovered.current());
    }

    @Test
    void rejectsAtDefaultThresholdOf20PerMinute() {
        clearWindow();
        // diagnosis-create 未被覆盖：默认 20 次 / 60 秒（docs/05 W2-06 验收口径）
        for (int i = 1; i <= 20; i++) {
            assertTrue(rateLimiter.tryAcquire(userId, RateLimitScene.DIAGNOSIS_CREATE).allowed(),
                    "第 " + i + " 次应放行");
        }
        RateLimitResult rejected = rateLimiter.tryAcquire(userId, RateLimitScene.DIAGNOSIS_CREATE);
        assertFalse(rejected.allowed());
        assertEquals(20, rejected.current());
        assertEquals(20, rejected.limit());
        assertTrue(rejected.retryAfterSeconds() >= 1 && rejected.retryAfterSeconds() <= 60);
    }

    @Test
    void differentUsersDoNotInterfere() {
        clearWindow();
        long otherUserId = 9_202_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
        try {
            // 主用户打满窗口
            for (int i = 0; i < 3; i++) {
                assertTrue(rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE).allowed());
            }
            assertFalse(rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE).allowed());
            // 其他用户不受影响
            RateLimitResult other = rateLimiter.tryAcquire(otherUserId, RateLimitScene.INTERVIEW_CREATE);
            assertTrue(other.allowed());
            assertEquals(1, other.current());
        } finally {
            Set<String> keys = redisTemplate.keys("rl:*:" + otherUserId);
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        }
    }

    @Test
    void concurrentRequestsNeverExceedLimit() throws Exception {
        clearWindow();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (rateLimiter.tryAcquire(userId, RateLimitScene.INTERVIEW_CREATE).allowed()) {
                    allowed.incrementAndGet();
                } else {
                    rejected.incrementAndGet();
                }
            }));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(3, allowed.get());
        assertEquals(threads - 3, rejected.get());
    }
}
