package com.peilian.bootstrap.interview;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peilian.common.BizException;
import com.peilian.common.ErrorCode;
import com.peilian.common.PageResult;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionDetailResponse;
import com.peilian.interview.internal.dto.QuestionImportResult;
import com.peilian.interview.internal.dto.QuestionSummaryResponse;
import com.peilian.interview.internal.dto.QuestionUpsertRequest;
import com.peilian.interview.internal.service.QuestionService;
import com.peilian.resume.internal.dto.JobTargetCreatedResponse;
import com.peilian.resume.internal.dto.JobTargetDetailResponse;
import com.peilian.resume.internal.dto.JobTargetRequest;
import com.peilian.resume.internal.dto.JobTargetSummaryResponse;
import com.peilian.resume.internal.service.JobTargetService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-01 集成测试（真实 MySQL）：V3 迁移 5 张表、题库 JSONL 导入 100 题与错误行明细、
 * 题目 CRUD/上下线/分页筛选、全文索引可用、目标岗位 CRUD 与归属校验。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=QuestionBankIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class QuestionBankIntegrationTest extends TestcontainersSupport {

    private static final String STEM_PREFIX = "IT-W2-01-";

    @Autowired
    private QuestionService questionService;
    @Autowired
    private JobTargetService jobTargetService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ObjectMapper objectMapper;

    private long userId;

    @BeforeEach
    void setUp() {
        userId = 9_000_000_000_000_000_000L + ThreadLocalRandom.current().nextLong(1, 1_000_000_000L);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM questions WHERE stem LIKE ?", STEM_PREFIX + "%");
        jdbcTemplate.update("DELETE FROM job_targets WHERE user_id = ?", userId);
    }

    @Test
    void v3MigrationCreatesFiveInterviewTables() {
        List<String> tables = jdbcTemplate.queryForList("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = DATABASE()
                   AND table_name IN ('questions','question_vectors','interview_sessions','interview_turns','interview_reports')
                 ORDER BY table_name
                """, String.class);

        assertEquals(List.of("interview_reports", "interview_sessions", "interview_turns", "question_vectors", "questions"),
                tables);
    }

    @Test
    void importHundredQuestionsAndReportBadLines() throws Exception {
        StringBuilder jsonl = new StringBuilder();
        String[] categories = {"JAVA_BASIC", "JVM", "CONCURRENCY", "MYSQL", "REDIS", "SPRING", "NETWORK", "MQ", "OS", "PROJECT"};
        for (int i = 1; i <= 100; i++) {
            String category = categories[(i - 1) % categories.length];
            String stem = (i % 10 == 0) ? STEM_PREFIX + i + " 请谈谈并发编程中的可见性问题" : STEM_PREFIX + i + " 第 " + i + " 题题干";
            jsonl.append("""
                    {"stem":"%s","category":"%s","difficulty":"%s","referenceAnswer":"参考答案 %d","tags":["Java","%s"],"rubricPoints":["要点A","要点B"]}
                    """.formatted(stem, category, i % 3 == 0 ? "HARD" : (i % 2 == 0 ? "NORMAL" : "EASY"), i, category).trim())
                    .append('\n');
        }
        jsonl.append("not-json-line\n");
        jsonl.append("{\"category\":\"JAVA_BASIC\",\"difficulty\":\"EASY\",\"referenceAnswer\":\"缺少题干\"}\n");

        QuestionImportResult result = questionService.importJsonl(jsonl.toString());

        assertEquals(100, result.imported());
        assertEquals(2, result.failed());
        assertEquals(List.of(101, 102), result.errors().stream().map(QuestionImportResult.ImportError::line).toList());
        assertTrue(result.errors().get(1).message().contains("stem"));
        assertEquals(100, countByPrefix());
        assertTrue(countFulltextMatches("并发") >= 1, "全文索引（ngram）应能命中包含“并发”的题干");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT category, difficulty, tags, source, status, rubric_json FROM questions WHERE stem = ?",
                STEM_PREFIX + "1 第 1 题题干");
        assertEquals("JAVA_BASIC", row.get("category"));
        assertEquals("EASY", row.get("difficulty"));
        assertEquals("Java,JAVA_BASIC", row.get("tags"));
        assertEquals("IMPORT", row.get("source"));
        assertEquals(1, ((Number) row.get("status")).intValue());
        JsonNode rubric = objectMapper.readTree(String.valueOf(row.get("rubric_json")));
        assertEquals(2, rubric.get("points").size());
        assertEquals("要点A", rubric.get("points").get(0).asText());
    }

    @Test
    void adminCreateUpdateStatusAndFilter() {
        QuestionCreatedResponse created = questionService.create(new QuestionUpsertRequest(
                null, "redis", "normal", STEM_PREFIX + "admin 题干", "参考答案", "Redis,缓存", List.of("要点1")));
        assertNotNull(created.id());

        QuestionDetailResponse detail = questionService.get(created.id());
        assertEquals("REDIS", detail.category());
        assertEquals("NORMAL", detail.difficulty());
        assertEquals(List.of("要点1"), detail.rubricPoints());
        assertEquals("ADMIN", detail.source());
        assertEquals(1, detail.status());

        PageResult<QuestionSummaryResponse> page = questionService.page(1, 20, null, "REDIS", "NORMAL", 1, STEM_PREFIX);
        assertTrue(page.getList().stream().anyMatch(q -> created.id().equals(q.id())));

        QuestionDetailResponse updated = questionService.update(created.id(), new QuestionUpsertRequest(
                "JAVA_BACKEND", "MYSQL", "HARD", STEM_PREFIX + "admin 新题干", "新答案", "MySQL", List.of("新要点")));
        assertEquals("MYSQL", updated.category());
        assertEquals("HARD", updated.difficulty());
        assertEquals(STEM_PREFIX + "admin 新题干", updated.stem());
        assertEquals(List.of("新要点"), updated.rubricPoints());
        assertEquals("ADMIN", updated.source());

        questionService.updateStatus(created.id(), 0);
        assertEquals(0, questionService.get(created.id()).status());
        assertEquals(1, questionService.page(1, 20, null, "MYSQL", "HARD", 0, STEM_PREFIX).getTotal());
        assertEquals(0, questionService.page(1, 20, null, "MYSQL", "HARD", 1, STEM_PREFIX).getTotal());
    }

    @Test
    void v8MigrationSeedsAtLeastHundredQuestions() {
        Integer seeded = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE source = 'SEED' AND status = 1", Integer.class);

        assertTrue(seeded != null && seeded >= 100, "V8 种子题库应至少 100 题，实际 " + seeded);
        Integer withRubric = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE source = 'SEED' AND rubric_json IS NOT NULL", Integer.class);
        assertTrue(withRubric != null && withRubric >= 100, "种子题应带 rubricPoints 得分点");
    }

    @Test
    void seedFileImportsCleanlyViaService() throws IOException {
        Path seedFile = Path.of("..", "..", "deploy", "seed", "questions-v1.jsonl").normalize();
        Assumptions.assumeTrue(Files.isRegularFile(seedFile), "seed file not found: " + seedFile.toAbsolutePath());
        String content = Files.readString(seedFile, StandardCharsets.UTF_8);
        long lines = content.lines().filter(l -> !l.isBlank()).count();
        long maxIdBefore = maxQuestionId();
        try {
            QuestionImportResult result = questionService.importJsonl(content);

            assertEquals((int) lines, result.imported());
            assertEquals(0, result.failed(), "种子文件不应有错误行: " + result.errors());
            assertEquals((int) lines, (int) jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM questions WHERE id > ? AND source = 'IMPORT'", Integer.class, maxIdBefore));
        } finally {
            jdbcTemplate.update("DELETE FROM questions WHERE id > ? AND source = 'IMPORT'", maxIdBefore);
        }
    }

    private long maxQuestionId() {
        Long max = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM questions", Long.class);
        return max == null ? 0L : max;
    }

    @Test
    void jobTargetCrudRoundTrip() {
        String jd = "岗位职责：负责后端服务设计与开发，熟练掌握 Java、Spring Boot、MySQL、Redis，熟悉分布式系统与消息队列。";
        JobTargetCreatedResponse created = jobTargetService.create(userId, new JobTargetRequest("Java 后端开发", jd));
        assertNotNull(created.id());
        assertNotNull(created.createdAt());

        PageResult<JobTargetSummaryResponse> page = jobTargetService.list(userId, 1, 20);
        assertEquals(1, page.getTotal());
        assertEquals(created.id(), page.getList().get(0).id());
        assertTrue(page.getList().get(0).jdPreview().startsWith("岗位职责：负责后端服务设计与开发"));

        JobTargetDetailResponse detail = jobTargetService.get(userId, created.id());
        assertEquals(jd, detail.jdText());
        assertEquals("Java 后端开发", detail.title());

        // 他人不可见：换一个 userId 查 → 404
        BizException otherUser = assertThrows(BizException.class,
                () -> jobTargetService.get(userId + 1, created.id()));
        assertEquals(ErrorCode.NOT_FOUND, otherUser.errorCode());

        jobTargetService.softDelete(userId, created.id());
        assertEquals(0, jobTargetService.list(userId, 1, 20).getTotal());
        BizException deleted = assertThrows(BizException.class, () -> jobTargetService.get(userId, created.id()));
        assertEquals(ErrorCode.NOT_FOUND, deleted.errorCode());
        // 已软删记录仍在表中（软删，可追溯）
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM job_targets WHERE id = ? AND deleted_at IS NOT NULL", Integer.class, created.id()));
    }

    private int countByPrefix() {
        Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM questions WHERE stem LIKE ?", Integer.class,
                STEM_PREFIX + "%");
        return n == null ? 0 : n;
    }

    private int countFulltextMatches(String keyword) {
        Integer n = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM questions
                 WHERE stem LIKE ? AND MATCH(stem, tags) AGAINST (? IN BOOLEAN MODE)
                """, Integer.class, STEM_PREFIX + "%", keyword);
        return n == null ? 0 : n;
    }
}
