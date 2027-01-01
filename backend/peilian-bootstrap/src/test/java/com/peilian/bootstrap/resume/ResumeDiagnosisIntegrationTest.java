package com.peilian.bootstrap.resume;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.resume.internal.dto.DiagnosisCreateResponse;
import com.peilian.resume.internal.dto.DiagnosisDetailResponse;
import com.peilian.resume.internal.diag.DiagnosisWorker;
import com.peilian.resume.internal.service.ResumeDiagnosisService;
import com.peilian.user.api.QuotaService;
import com.peilian.user.api.QuotaType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-05 集成测试（真实 MySQL + Redis）：诊断全链路（创建 → 手动 tick → SUCCEEDED 含 5 条建议
 * 与 AI 记账）、幂等重放、同 key 不同请求体 409、配额 20029、越权 404、未解析 409、岗位被删后
 * 处理置 FAILED。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=ResumeDiagnosisIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class ResumeDiagnosisIntegrationTest extends TestcontainersSupport {

    @Autowired
    private ResumeDiagnosisService diagnosisService;
    @Autowired
    private DiagnosisWorker diagnosisWorker;
    @Autowired
    private QuotaService quotaService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private long userId;
    private long resumeId;
    private long jobTargetId;

    @BeforeEach
    void setUp() {
        userId = 9_200_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
        resumeId = insertResume("PARSED");
        jobTargetId = insertJobTarget("Java 后端（校招）",
                "负责订单系统的开发与优化，需要熟悉 MySQL 索引与事务、Redis 缓存、高并发场景，熟悉 Spring Boot");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM llm_call_logs WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM resume_diagnoses WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM resumes WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM job_targets WHERE user_id = ?", userId);
        Set<String> idemKeys = redisTemplate.keys("idem:" + userId + ":*");
        if (idemKeys != null && !idemKeys.isEmpty()) {
            redisTemplate.delete(idemKeys);
        }
        Set<String> quotaKeys = redisTemplate.keys("quota:" + userId + ":*");
        if (quotaKeys != null && !quotaKeys.isEmpty()) {
            redisTemplate.delete(quotaKeys);
        }
    }

    // ---------- 用例 ----------

    @Test
    void fullFlowSucceedsWithFiveSuggestionsAndLedger() {
        DiagnosisCreateResponse created = diagnosisService
                .create(userId, resumeId, jobTargetId, "key-flow-1").response();
        assertEquals("PENDING", created.status());

        // 手动驱动 Worker 消费（异步链路在测试中确定性推进）
        diagnosisWorker.tick();

        DiagnosisDetailResponse detail = diagnosisService.get(userId, created.diagnosisId());
        assertEquals("SUCCEEDED", detail.status());
        assertNotNull(detail.score());
        assertTrue(detail.score() >= 0 && detail.score() <= 100);
        assertNotNull(detail.result());
        assertEquals(5, detail.result().suggestions().size());
        assertTrue(detail.result().summary() != null && !detail.result().summary().isBlank());
        // 覆盖度：JD 提到 MySQL/Redis/Spring Boot，简历文本含 MySQL 与 Spring Boot
        assertTrue(detail.result().matchedSkills().toString().contains("MySQL"));
        assertTrue(detail.result().missingSkills().toString().contains("Redis"));

        // AI 记账：RESUME_DIAG 调用带 trace_id 与 user_id
        Integer logs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM llm_call_logs WHERE user_id = ? AND scene = 'RESUME_DIAG' "
                        + "AND success = 1 AND trace_id <> ''",
                Integer.class, userId);
        assertEquals(1, logs);
    }

    @Test
    void idempotentReplayReturnsSameDiagnosis() {
        DiagnosisCreateResponse first = diagnosisService
                .create(userId, resumeId, jobTargetId, "key-replay").response();
        ResumeDiagnosisService.DiagnosisCreateOutcome replay =
                diagnosisService.create(userId, resumeId, jobTargetId, "key-replay");
        assertEquals(first.diagnosisId(), replay.response().diagnosisId());
        assertTrue(replay.replayed());
    }

    @Test
    void sameKeyDifferentRequestBodyRejected() {
        diagnosisService.create(userId, resumeId, jobTargetId, "key-conflict");
        long otherResumeId = insertResume("PARSED");
        BizException ex = assertThrows(BizException.class,
                () -> diagnosisService.create(userId, otherResumeId, jobTargetId, "key-conflict"));
        assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, ex.errorCode());
    }

    @Test
    void quotaExhaustedReturns20029() {
        for (int i = 0; i < 5; i++) {
            quotaService.tryConsume(userId, QuotaType.RESUME_DIAG);
        }
        BizException ex = assertThrows(BizException.class,
                () -> diagnosisService.create(userId, resumeId, jobTargetId, "key-quota"));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, ex.errorCode());
        // 诊断记录未创建
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM resume_diagnoses WHERE user_id = ?", Integer.class, userId);
        assertEquals(0, rows);
    }

    @Test
    void crossUserAccessReturns404() {
        DiagnosisCreateResponse created = diagnosisService
                .create(userId, resumeId, jobTargetId, "key-authz").response();
        long stranger = userId + 1;
        BizException ex = assertThrows(BizException.class,
                () -> diagnosisService.get(stranger, created.diagnosisId()));
        assertEquals(ErrorCode.NOT_FOUND, ex.errorCode());
    }

    @Test
    void notParsedResumeRejected409() {
        long parsingResumeId = insertResume("PARSING");
        BizException ex = assertThrows(BizException.class,
                () -> diagnosisService.create(userId, parsingResumeId, jobTargetId, "key-notparsed"));
        assertEquals(ErrorCode.CONFLICT, ex.errorCode());
    }

    @Test
    void missingJobTargetAfterCreateMarksFailed() {
        DiagnosisCreateResponse created = diagnosisService
                .create(userId, resumeId, jobTargetId, "key-deleted").response();
        jdbcTemplate.update("DELETE FROM job_targets WHERE id = ?", jobTargetId);

        diagnosisWorker.tick();

        DiagnosisDetailResponse detail = diagnosisService.get(userId, created.diagnosisId());
        assertEquals("FAILED", detail.status());
        assertNotNull(detail.errorMsg());
        assertNull(detail.result());
        // docs/06 第 7 节：失败退当日配额（创建扣 1 次，失败退回 → 已用归 0）
        Integer diagUsed = jdbcTemplate.queryForObject(
                "SELECT diag_used FROM user_quota WHERE user_id = ?", Integer.class, userId);
        assertEquals(0, diagUsed);
    }

    // ---------- 桩数据 ----------

    private long insertResume(String parseStatus) {
        String parsedJson = "{\"schemaVersion\":1,\"name\":\"测试用户\",\"skills\":[\"Java\",\"MySQL\",\"Spring Boot\"]}";
        jdbcTemplate.update("""
                INSERT INTO resumes (user_id, file_name, storage_key, file_hash, file_size,
                                     parse_status, parsed_json, masked_text)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, userId, "it-resume-" + UUID.randomUUID() + ".pdf",
                "it/" + UUID.randomUUID() + ".pdf", "hash-" + UUID.randomUUID(), 1024,
                parseStatus,
                "PARSED".equals(parseStatus) ? parsedJson : null,
                "PARSED".equals(parseStatus)
                        ? "测试用户 华南理工 本科 Java 后端方向，技能：Java、Spring Boot、MySQL。"
                          + "项目：订单系统缓存一致性改造，QPS 提升 3 倍"
                        : null);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM resumes WHERE user_id = ? ORDER BY id DESC LIMIT 1", Long.class, userId);
    }

    private long insertJobTarget(String title, String jdText) {
        jdbcTemplate.update("INSERT INTO job_targets (user_id, title, jd_text) VALUES (?, ?, ?)",
                userId, title, jdText);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM job_targets WHERE user_id = ? ORDER BY id DESC LIMIT 1", Long.class, userId);
    }
}
