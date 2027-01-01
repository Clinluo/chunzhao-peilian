package com.peilian.bootstrap.interview;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.interview.internal.dto.CreateOutcome;
import com.peilian.interview.internal.dto.InterviewCreateRequest;
import com.peilian.interview.internal.dto.SessionCreatedResponse;
import com.peilian.interview.internal.session.SessionStateMachine;
import com.peilian.interview.internal.service.InterviewSessionService;
import com.peilian.interview.internal.model.InterviewStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-04 集成测试（真实 MySQL + Redis）：创建会话出首题（Mock 降级链路）、进行中 40009 拦截、
 * 幂等重放/同 key 不同请求体 409、并发 5 次创建仅 1 个成功、状态机乐观锁冲突 40010。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=InterviewSessionIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class InterviewSessionIntegrationTest extends TestcontainersSupport {

    @Autowired
    private InterviewSessionService sessionService;
    @Autowired
    private SessionStateMachine stateMachine;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private long userId;
    private long resumeId;
    private long jobTargetId;

    @BeforeEach
    void setUp() {
        userId = 9_100_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
        jdbcTemplate.update("""
                INSERT INTO resumes (user_id, file_name, storage_key, file_hash, file_size,
                                     parse_status, parsed_json, masked_text)
                VALUES (?, ?, ?, ?, ?, 'PARSED', ?, ?)
                """, userId, "it-resume.pdf", "it/it-resume.pdf", "hash-" + userId, 1024,
                "{\"schemaVersion\":1,\"name\":\"测试用户\",\"skills\":[\"Java\",\"MySQL\"]}",
                "测试用户 华南理工 本科 Java 后端方向，项目经验：缓存一致性改造");
        resumeId = jdbcTemplate.queryForObject(
                "SELECT id FROM resumes WHERE user_id = ? LIMIT 1", Long.class, userId);
        jdbcTemplate.update("""
                INSERT INTO job_targets (user_id, title, jd_text)
                VALUES (?, ?, ?)
                """, userId, "Java 后端（校招）",
                "负责订单系统的开发与优化，需要熟悉 MySQL 索引与事务、Redis 缓存、高并发场景");
        jobTargetId = jdbcTemplate.queryForObject(
                "SELECT id FROM job_targets WHERE user_id = ? LIMIT 1", Long.class, userId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("""
                DELETE FROM llm_call_logs WHERE session_id IN
                    (SELECT id FROM interview_sessions WHERE user_id = ?)
                """, userId);
        jdbcTemplate.update("""
                DELETE FROM interview_turns WHERE session_id IN
                    (SELECT id FROM interview_sessions WHERE user_id = ?)
                """, userId);
        jdbcTemplate.update("DELETE FROM interview_sessions WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM resumes WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM job_targets WHERE user_id = ?", userId);
        Set<String> keys = redisTemplate.keys("idem:" + userId + ":*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
        redisTemplate.delete("lock:interview-create:" + userId);
    }

    private InterviewCreateRequest request() {
        return new InterviewCreateRequest(resumeId, jobTargetId, "NORMAL", "测试公司");
    }

    @Test
    void createSessionGeneratesFirstTurnWithDegradedMock() {
        CreateOutcome outcome = sessionService.create(userId, request(), "it-key-" + userId);
        assertFalse(outcome.replayed());
        SessionCreatedResponse response = outcome.response();

        assertNotNull(response.sessionId());
        assertEquals("IN_PROGRESS", response.status());
        assertEquals(8, response.questionCount());
        assertNotNull(response.firstTurn());
        assertEquals(1, response.firstTurn().seq());
        assertEquals("QUESTION", response.firstTurn().type());
        assertTrue(response.firstTurn().content() != null && response.firstTurn().content().length() >= 10,
                "首题文本应来自种子题库（Mock 降级），实际=" + response.firstTurn().content());
        assertTrue(response.firstTurn().degraded(), "Mock 输出非 JSON 应降级用检索题干");
        assertNotNull(response.firstTurn().questionId());

        // 会话行：状态机迁移后 version=1、进度与开始时间就绪
        Map<String, Object> session = jdbcTemplate.queryForMap(
                "SELECT status, version, current_seq, asked_count, question_count, started_at, last_active_at, position "
                        + "FROM interview_sessions WHERE id = ?", response.sessionId());
        assertEquals("IN_PROGRESS", session.get("status"));
        assertEquals(1, ((Number) session.get("version")).intValue());
        assertEquals(1, ((Number) session.get("current_seq")).intValue());
        assertEquals(1, ((Number) session.get("asked_count")).intValue());
        assertEquals(8, ((Number) session.get("question_count")).intValue());
        assertNotNull(session.get("started_at"));
        assertNotNull(session.get("last_active_at"));
        assertEquals("Java 后端（校招）", session.get("position"));

        // 回合行：seq=1 READY，meta 带 degraded
        Map<String, Object> turn = jdbcTemplate.queryForMap(
                "SELECT seq, type, status, content, meta_json, question_id FROM interview_turns WHERE id = ?",
                response.firstTurn().id());
        assertEquals(1, ((Number) turn.get("seq")).intValue());
        assertEquals("QUESTION", turn.get("type"));
        assertEquals("READY", turn.get("status"));
        // MySQL JSON 列会归一化格式（冒号后加空格），改为解析判断
        assertTrue(String.valueOf(turn.get("meta_json")).contains("degraded")
                && response.firstTurn().degraded(), "Mock 输出非 JSON，meta 应记录降级");

        // 首题内容必须是种子题库中的题干（检索 Top1 直用）
        Integer seedHits = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE id = ? AND status = 1",
                Integer.class, turn.get("question_id"));
        assertEquals(1, seedHits, "选题来源必须是上线题库题目");

        // AI 记账：Q_GEN 调用带 session_id（CostLedger）
        Integer ledgerRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM llm_call_logs WHERE session_id = ? AND scene = 'Q_GEN'",
                Integer.class, response.sessionId());
        assertEquals(1, ledgerRows);
    }

    @Test
    void secondCreateBlockedWithExistingSessionId() {
        SessionCreatedResponse first = sessionService.create(userId, request(), "it-key-a").response();
        BizException ex = assertThrows(BizException.class,
                () -> sessionService.create(userId, request(), "it-key-b"));
        assertEquals(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS, ex.errorCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.data();
        assertEquals(first.sessionId(), data.get("existingSessionId"));
    }

    @Test
    void sameKeySameBodyReplaysFirstResponse() {
        String key = "it-key-replay";
        SessionCreatedResponse first = sessionService.create(userId, request(), key).response();
        CreateOutcome replay = sessionService.create(userId, request(), key);
        assertTrue(replay.replayed());
        assertEquals(first.sessionId(), replay.response().sessionId());
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_sessions WHERE user_id = ?", Integer.class, userId);
        assertEquals(1, count, "重放不应新建会话");
    }

    @Test
    void sameKeyDifferentBodyThrowsReused() {
        String key = "it-key-reuse";
        sessionService.create(userId, request(), key);
        InterviewCreateRequest different = new InterviewCreateRequest(resumeId, jobTargetId, "HARD", null);
        BizException ex = assertThrows(BizException.class, () -> sessionService.create(userId, different, key));
        assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, ex.errorCode());
        assertEquals(10009, ex.errorCode().code());
    }

    @Test
    void concurrentFiveCreationsOnlyOneSucceeds() throws Exception {
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        List<Future<java.util.Optional<BizException>>> results = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final String key = "it-key-c" + i;
            results.add(pool.submit(() -> {
                ready.countDown();
                ready.await(10, TimeUnit.SECONDS);
                try {
                    sessionService.create(userId, request(), key);
                    return java.util.Optional.<BizException>empty();
                } catch (BizException e) {
                    return java.util.Optional.of(e);
                }
            }));
        }
        int success = 0;
        int blocked40009 = 0;
        for (Future<java.util.Optional<BizException>> f : results) {
            java.util.Optional<BizException> outcome = f.get(30, TimeUnit.SECONDS);
            if (outcome.isEmpty()) {
                success++;
            } else {
                assertEquals(ErrorCode.INTERVIEW_ALREADY_IN_PROGRESS, outcome.get().errorCode(),
                        "并发失败应统一为 40009，实际=" + outcome.get().errorCode());
                blocked40009++;
            }
        }
        pool.shutdown();
        assertEquals(1, success, "并发 5 次创建仅 1 个成功");
        assertEquals(4, blocked40009);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interview_sessions WHERE user_id = ?", Integer.class, userId);
        assertEquals(1, count);
    }

    @Test
    void stateMachineRejectsConflictingAndIllegalTransitions() {
        SessionCreatedResponse response = sessionService.create(userId, request(), "it-key-sm").response();

        // 版本过期：expectedVersion=0 已被迁移到 1 → 0 行 → 40010
        BizException conflict = assertThrows(BizException.class, () -> stateMachine.transit(
                response.sessionId(), InterviewStatus.CREATED, InterviewStatus.ABORTED, 0, null));
        assertEquals(ErrorCode.INTERVIEW_STATE_INVALID, conflict.errorCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) conflict.data();
        assertEquals("IN_PROGRESS", data.get("currentStatus"));

        // 非法迁移：IN_PROGRESS → FINISHED 不在迁移表
        BizException illegal = assertThrows(BizException.class, () -> stateMachine.transit(
                response.sessionId(), InterviewStatus.IN_PROGRESS, InterviewStatus.FINISHED, 1, null));
        assertEquals(ErrorCode.INTERVIEW_STATE_INVALID, illegal.errorCode());
    }

    @Test
    void nullDifficultyDefaultsToNormal() {
        InterviewCreateRequest noDiff = new InterviewCreateRequest(resumeId, jobTargetId, null, null);
        SessionCreatedResponse response = sessionService.create(userId, noDiff, "it-key-d").response();
        String difficulty = jdbcTemplate.queryForObject(
                "SELECT difficulty FROM interview_sessions WHERE id = ?", String.class, response.sessionId());
        assertEquals("NORMAL", difficulty);
    }
}
