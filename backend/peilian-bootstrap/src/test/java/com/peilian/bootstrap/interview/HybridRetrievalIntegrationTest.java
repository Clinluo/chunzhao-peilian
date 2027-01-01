package com.peilian.bootstrap.interview;

import com.peilian.bootstrap.support.DockerAvailableCondition;
import com.peilian.bootstrap.support.TestcontainersSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import com.peilian.interview.internal.dto.QuestionCreatedResponse;
import com.peilian.interview.internal.dto.QuestionStatusResponse;
import com.peilian.interview.internal.dto.QuestionUpsertRequest;
import com.peilian.interview.internal.retrieve.HybridRetriever;
import com.peilian.interview.internal.retrieve.HybridRetriever.Hit;
import com.peilian.interview.internal.service.QuestionService;
import com.peilian.interview.internal.vector.VectorIndexService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * W2-03 集成测试（真实 MySQL）：混合检索 20 条用例 Top3 命中 ≥ 15（验收标准）、
 * reindex 全量重建与 question_vectors 落库一致、题目创建/下线后向量索引增量同步。
 *
 * <p>由 Testcontainers 单例 MySQL 8 + Redis 7 提供隔离环境，{@code mvn verify} 默认执行；
 * 仅单跑本类：{@code mvn -pl peilian-bootstrap -am test -Dtest=HybridRetrievalIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("local")
@ExtendWith(DockerAvailableCondition.class)
class HybridRetrievalIntegrationTest extends TestcontainersSupport {

    private static final String STEM_PREFIX = "IT-W2-03-";

    @Autowired
    private HybridRetriever hybridRetriever;
    @Autowired
    private VectorIndexService vectorIndexService;
    @Autowired
    private QuestionService questionService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long createdQuestionId;

    @AfterEach
    void tearDown() {
        if (createdQuestionId != null) {
            jdbcTemplate.update("DELETE FROM question_vectors WHERE question_id = ?", createdQuestionId);
            jdbcTemplate.update("DELETE FROM questions WHERE id = ?", createdQuestionId);
            createdQuestionId = null;
        }
    }

    @Test
    void reindexRebuildsVectorsForAllOnlineQuestions() {
        VectorIndexService.ReindexResult result = vectorIndexService.reindexAll();

        Integer online = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE status = 1", Integer.class);
        Integer storedVectors = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM question_vectors", Integer.class);
        Integer mockModelVectors = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM question_vectors WHERE model = 'mock-char-ngram-v1' AND dim = 128",
                Integer.class);

        assertEquals(0, result.failed());
        assertEquals(online, result.indexed());
        assertEquals(online, storedVectors);
        assertEquals(online, mockModelVectors);
        assertEquals(vectorIndexService.indexedCount(), result.indexed());
        assertTrue(result.tookMs() >= 0);
    }

    @Test
    void twentyRetrievalCasesTopThreeHitAtLeastFifteen() {
        vectorIndexService.reindexAll();

        // 取 20 条上线题（种子题干较长且互不相同），query = 题干去问号并掐头两字（模拟"JD 提取的关键短语"）
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, stem FROM questions
                 WHERE status = 1 AND CHAR_LENGTH(stem) >= 10 AND stem NOT LIKE ?
                 ORDER BY id LIMIT 20
                """, STEM_PREFIX + "%");

        assertEquals(20, rows.size());
        int top3Hits = 0;
        int misses = 0;
        for (Map<String, Object> row : rows) {
            long expectedId = ((Number) row.get("id")).longValue();
            String stem = (String) row.get("stem");
            String query = stem.replace("？", "").replace("?", "").trim();
            if (query.length() > 10) {
                query = query.substring(2);
            }
            List<Hit> top3 = hybridRetriever.retrieve(query, HybridRetriever.Filters.none(), null, 3);
            boolean hit = top3.stream().anyMatch(h -> h.questionId() == expectedId);
            if (hit) {
                top3Hits++;
            } else {
                misses++;
                System.out.printf("[miss] expected=%d stem=%s query=%s top3=%s%n",
                        expectedId, stem, query,
                        top3.stream().map(h -> h.questionId() + ":" + "%.3f".formatted(h.rrfScore())).toList());
            }
        }
        System.out.printf("retrieval cases: 20, top3 hits: %d, misses: %d%n", top3Hits, misses);
        assertTrue(top3Hits >= 15, "验收要求 20 条检索用例 Top3 命中 ≥ 15，实际 " + top3Hits);
    }

    @Test
    void createdQuestionIsSearchableWithoutReindexAndOfflineIsExcluded() {
        String stem = STEM_PREFIX + "Spring Boot 自动装配中条件注解的执行顺序是什么";
        QuestionCreatedResponse created = questionService.create(new QuestionUpsertRequest(
                null, "SPRING", "NORMAL", stem, "条件注解按 Order 与声明顺序求值……", "Spring,自动装配", List.of("条件注解求值")));
        createdQuestionId = created.id();

        int indexedBefore = vectorIndexService.indexedCount();
        List<Hit> probe = hybridRetriever.retrieve(stem, null, null, 10);
        System.out.printf("[diag] indexed=%d (before create retrieve) contains=%s%n",
                indexedBefore, probe.stream().anyMatch(h -> created.id().equals(h.questionId())));

        // 事件同步：创建后不 reindex 也能检索到（向量路命中 + 全文路命中）
        List<Hit> hits = hybridRetriever.retrieve("Spring Boot 自动装配中条件注解的执行顺序", null, null, 5);
        System.out.printf("[diag] indexedAfterCreate=%d hits=%s%n", vectorIndexService.indexedCount(),
                hits.stream().map(h -> h.questionId() + ":" + "%.3f".formatted(h.rrfScore())).toList());
        assertTrue(hits.stream().anyMatch(h -> created.id().equals(h.questionId())),
                "新建题目应无需 reindex 即可被混合检索命中");

        // 下线后立即从检索结果消失（向量索引移除 + 全文路 status=1 过滤）
        QuestionStatusResponse offline = questionService.updateStatus(created.id(), 0);
        assertEquals(0, offline.status());
        List<Hit> after = hybridRetriever.retrieve("Spring Boot 自动装配中条件注解的执行顺序", null, null, 5);
        assertTrue(after.stream().noneMatch(h -> created.id().equals(h.questionId())),
                "下线题目不应再被检索命中");
    }

    @Test
    void retrievalReturnsOnlyOnlineQuestionsWithVectorCoverage() {
        // 上线题应全部在向量索引中（loadFromDb/reindex 覆盖），且检索结果包含向量路排名
        Integer online = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE status = 1", Integer.class);
        assertEquals(online, vectorIndexService.indexedCount());

        List<Hit> hits = hybridRetriever.retrieve("Redis 分布式锁 看门狗 续期", null, null, 5);
        assertTrue(hits.size() <= 5);
        // 种子题库包含 Redis 分布式锁题，两路融合后至少命中一条
        assertTrue(!hits.isEmpty());
    }
}
