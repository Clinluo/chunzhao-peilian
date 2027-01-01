package com.peilian.bootstrap.quota;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaSnapshot;
import com.peilian.user.api.QuotaType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配额并发验收（W1-05）：真实 MySQL + Redis 下 10 线程并发扣 3 额度，仅 3 次成功。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=QuotaConcurrencyIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class QuotaConcurrencyIntegrationTest extends TestcontainersSupport {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private QuotaService quotaService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Value("${peilian.quota.interview-per-day:3}")
    private int interviewPerDay;

    @Value("${peilian.quota.resume-diag-per-day:5}")
    private int resumeDiagPerDay;

    private final LocalDate today = LocalDate.now(ZONE);
    private long userId;

    @BeforeEach
    void setUp() {
        // 不与真实注册用户冲突的测试用户 ID；user_quota 无外键，用完即删
        userId = 900_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
        cleanup();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        jdbcTemplate.update("DELETE FROM user_quota WHERE user_id = ?", userId);
        redis.delete(redisKey(QuotaType.INTERVIEW));
        redis.delete(redisKey(QuotaType.RESUME_DIAG));
    }

    private String redisKey(QuotaType type) {
        return "quota:" + userId + ":" + today.format(DateTimeFormatter.BASIC_ISO_DATE) + ":" + type.code();
    }

    @Test
    void tenConcurrentConsumesWithLimitThreeOnlyThreeSucceed() throws Exception {
        assertEquals(3, interviewPerDay, "本测试假设本地配额为默认值 3（.env PEILIAN_QUOTA_INTERVIEW_PER_DAY）");

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        quotaService.tryConsume(userId, QuotaType.INTERVIEW, today);
                        return true;
                    } catch (BizException e) {
                        if (e.errorCode() != ErrorCode.QUOTA_EXCEEDED) {
                            throw e;
                        }
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "线程未就绪");
            start.countDown();

            int success = 0;
            int rejected = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(15, TimeUnit.SECONDS)) {
                    success++;
                } else {
                    rejected++;
                }
            }
            assertEquals(3, success, "并发 10 次扣 3 额度应恰好成功 3 次");
            assertEquals(7, rejected);
        } finally {
            pool.shutdownNow();
        }

        // MySQL 为准：已用 = 3；Redis 预检计数与 MySQL 对齐到上限
        Integer used = jdbcTemplate.queryForObject(
                "SELECT interview_used FROM user_quota WHERE user_id = ? AND usage_date = ?",
                Integer.class, userId, today);
        assertEquals(3, used);
        assertEquals("3", redis.opsForValue().get(redisKey(QuotaType.INTERVIEW)));

        QuotaSnapshot snapshot = quotaService.remaining(userId, today);
        assertEquals(3, snapshot.interviewLimit());
        assertEquals(3, snapshot.interviewUsed());
        assertEquals(0, snapshot.interviewRemaining());
        assertEquals(0, snapshot.diagUsed());

        // 退回 1 次后可再扣 1 次，再扣则 429/20029，且回退不会下溢
        quotaService.refund(userId, QuotaType.INTERVIEW, today);
        assertEquals(2, quotaService.remaining(userId, today).interviewUsed());
        quotaService.tryConsume(userId, QuotaType.INTERVIEW, today);
        assertEquals(3, quotaService.remaining(userId, today).interviewUsed());

        BizException exceeded = assertThrows(BizException.class,
                () -> quotaService.tryConsume(userId, QuotaType.INTERVIEW, today));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, exceeded.errorCode());
        assertEquals(429, exceeded.errorCode().httpStatus());
    }

    @Test
    void quotaIsIndependentPerTypeAndPerDay() {
        assertEquals(5, resumeDiagPerDay);
        for (int i = 0; i < 3; i++) {
            quotaService.tryConsume(userId, QuotaType.INTERVIEW, today);
        }
        assertThrows(BizException.class, () -> quotaService.tryConsume(userId, QuotaType.INTERVIEW, today));

        // 面试额度用尽不影响简历诊断额度
        for (int i = 1; i <= 5; i++) {
            assertEquals(i, quotaService.tryConsume(userId, QuotaType.RESUME_DIAG, today).used());
        }
        assertThrows(BizException.class, () -> quotaService.tryConsume(userId, QuotaType.RESUME_DIAG, today));

        // 次日自然日额度重置（新的一天从 0 开始）
        LocalDate tomorrow = today.plusDays(1);
        try {
            assertEquals(1, quotaService.tryConsume(userId, QuotaType.INTERVIEW, tomorrow).used());
            QuotaSnapshot nextDay = quotaService.remaining(userId, tomorrow);
            assertEquals(tomorrow, nextDay.date());
            assertEquals(1, nextDay.interviewUsed());
            assertEquals(2, nextDay.interviewRemaining());
            assertEquals(0, nextDay.diagUsed());
        } finally {
            jdbcTemplate.update("DELETE FROM user_quota WHERE user_id = ? AND usage_date = ?", userId, tomorrow);
            redis.delete("quota:" + userId + ":" + tomorrow.format(DateTimeFormatter.BASIC_ISO_DATE) + ":interview");
        }
    }
}
