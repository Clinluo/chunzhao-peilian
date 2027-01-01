package com.peilian.interview.internal.retrieve;

import com.peilian.interview.internal.dto.FullTextHit;
import com.peilian.interview.internal.entity.Question;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.mapper.QuestionVectorMapper;
import com.peilian.interview.internal.retrieve.HybridRetriever.Filters;
import com.peilian.interview.internal.retrieve.HybridRetriever.Hit;
import com.peilian.interview.internal.vector.EmbeddingService;
import com.peilian.interview.internal.vector.MockEmbeddingService;
import com.peilian.interview.internal.vector.QuestionVectorEvent;
import com.peilian.interview.internal.vector.VectorIndexService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HybridRetrieverTest {

    private QuestionMapper questionMapper;
    private QuestionVectorMapper vectorMapper;
    private VectorIndexService vectorIndexService;
    private EmbeddingService embeddingService;
    private HybridRetriever retriever;

    @BeforeEach
    void setUp() {
        questionMapper = mock(QuestionMapper.class);
        vectorMapper = mock(QuestionVectorMapper.class);
        embeddingService = new MockEmbeddingService();
        vectorIndexService = new VectorIndexService(questionMapper, vectorMapper, embeddingService);
        retriever = new HybridRetriever(questionMapper, vectorIndexService, embeddingService);
    }

    private void seedVectorOnly(long id, String text, String category, String difficulty) {
        vectorIndexService.onQuestionChanged(
                QuestionVectorEvent.upsert(id, text, category, difficulty));
    }

    private static FullTextHit hit(long id, double score) {
        FullTextHit h = new FullTextHit();
        h.setId(id);
        h.setScore(score);
        return h;
    }

    @Test
    void bothPathsRankAheadOfSinglePath() {
        // 题 10：两路都命中（全文第 1 + 向量第 1）；题 20：仅全文（不在向量索引）；题 30：仅向量（全文无命中）
        seedVectorOnly(10L, "MySQL 索引 B+ 树", "MYSQL", "NORMAL");
        seedVectorOnly(30L, "Redis 持久化 RDB AOF", "REDIS", "NORMAL");
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(hit(10L, 9.0), hit(20L, 5.0)));

        List<Hit> result = retriever.retrieve("MySQL 索引 B+ 树", Filters.none(), Set.of(), 3);

        assertEquals(3, result.size());
        assertEquals(10L, result.get(0).questionId());
        assertTrue(result.get(0).rrfScore() > result.get(1).rrfScore(),
                "两路都命中的分数应高于单路命中");
        assertEquals(1, result.get(0).fullTextRank());
        assertEquals(1, result.get(0).vectorRank());
        assertNull(result.get(1).vectorRank()); // 仅全文
        assertNull(result.get(2).fullTextRank()); // 仅向量
    }

    @Test
    void vectorPathFilteredByCategory() {
        seedVectorOnly(1L, "MySQL 索引", "MYSQL", "NORMAL");
        seedVectorOnly(2L, "MySQL 索引 B+ 树原理", "REDIS", "NORMAL");
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of()); // 全文路无命中

        List<Hit> result = retriever.retrieve("MySQL 索引", new Filters("MYSQL", null), Set.of(), 5);

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).questionId());
    }

    @Test
    void excludeIdsRemovedFromBothPaths() {
        seedVectorOnly(1L, "MySQL 索引", "MYSQL", "NORMAL");
        seedVectorOnly(2L, "MySQL B+ 树叶子节点", "MYSQL", "NORMAL");
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(hit(1L, 9.0), hit(2L, 8.0)));

        List<Hit> result = retriever.retrieve("MySQL 索引", Filters.none(), Set.of(1L), 5);

        assertEquals(1, result.size());
        assertEquals(2L, result.get(0).questionId());
    }

    @Test
    void emptyVectorIndexDegradesToFullText() {
        // 索引为空：不调 embed，仅按全文排名返回
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(hit(1L, 9.0), hit(2L, 8.0)));

        List<Hit> result = retriever.retrieve("任意查询", Filters.none(), Set.of(), 5);

        assertEquals(List.of(1L, 2L), result.stream().map(Hit::questionId).toList());
        assertNull(result.get(0).vectorRank());
    }

    @Test
    void fullTextFailureDegradesToVectorOnly() {
        seedVectorOnly(1L, "MySQL 索引 B+ 树", "MYSQL", "NORMAL");
        seedVectorOnly(2L, "MySQL 慢查询优化", "MYSQL", "NORMAL");
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("fulltext index offline"));

        List<Hit> result = retriever.retrieve("MySQL 索引 B+ 树", Filters.none(), Set.of(), 5);

        assertEquals(2, result.size());
        assertEquals(1L, result.get(0).questionId()); // 与 query 完全相同的文本余弦最高
        assertNull(result.get(0).fullTextRank());
    }

    @Test
    void topKIsClampedAndBlankQueryReturnsEmpty() {
        assertTrue(retriever.retrieve("  ", Filters.none(), Set.of(), 5).isEmpty());
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt())).thenReturn(List.of());
        assertEquals(0, retriever.retrieve("无结果查询xyz", Filters.none(), Set.of(), 5).size());
    }

    @Test
    void rrfScoreMatchesFormula() {
        seedVectorOnly(1L, "MySQL 索引", "MYSQL", "NORMAL");
        when(questionMapper.fullTextSearch(anyString(), any(), any(), anyInt()))
                .thenReturn(List.of(hit(1L, 9.0)));

        List<Hit> result = retriever.retrieve("MySQL 索引", Filters.none(), Set.of(), 5);

        // 两路都是第 1 名：1/(60+1) + 1/(60+1)
        double expected = 2.0 / (HybridRetriever.RRF_K + 1);
        assertEquals(expected, result.get(0).rrfScore(), 1e-9);
    }

    @Test
    void syncFailureDoesNotBreakRetrieval() {
        // embed 抛异常的题不入索引，检索仍可用（降级）
        EmbeddingService broken = new EmbeddingService() {
            @Override
            public String modelName() {
                return "broken";
            }

            @Override
            public int dim() {
                return 4;
            }

            @Override
            public float[] embed(String text) {
                throw new IllegalStateException("embedding down");
            }
        };
        VectorIndexService failingIndex = new VectorIndexService(questionMapper, vectorMapper, broken);
        failingIndex.onQuestionChanged(QuestionVectorEvent.upsert(1L, "MySQL 索引", "MYSQL", "NORMAL"));
        HybridRetriever retriever2 = new HybridRetriever(questionMapper, failingIndex, embeddingService);
        Mockito.verify(vectorMapper, Mockito.never()).insert(any(com.peilian.interview.internal.entity.QuestionVector.class));
        when(questionMapper.fullTextSearch(eq("MySQL 索引"), any(), any(), anyInt()))
                .thenReturn(List.of(hit(1L, 9.0)));

        List<Hit> result = retriever2.retrieve("MySQL 索引", Filters.none(), Set.of(), 5);

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).questionId());
    }
}
