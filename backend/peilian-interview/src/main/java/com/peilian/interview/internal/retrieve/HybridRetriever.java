package com.peilian.interview.internal.retrieve;

import com.peilian.interview.internal.dto.FullTextHit;
import com.peilian.interview.internal.mapper.QuestionMapper;
import com.peilian.interview.internal.vector.EmbeddingService;
import com.peilian.interview.internal.vector.InMemoryVectorIndex;
import com.peilian.interview.internal.vector.VectorIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 混合检索器（docs/06 第 5 节步骤 5；docs/05 W2-03）。
 *
 * <p>两路召回：MySQL 全文（MATCH AGAINST ngram，相关度降序前 {@value #CANDIDATES} 条）
 * + 内存向量（余弦 Top {@value #CANDIDATES}），用 RRF（Reciprocal Rank Fusion，k=60）
 * 融合：score(d) = Σ 1/(60 + rank_i(d))。RRF 只看排名不看原始分值，天然免去两路分数量纲对齐。
 * 向量路失败或为空时自动退化为纯全文排序（docs/06 5.4 降级要求）。
 *
 * <p>供 W2-04 出题（首题/追问选题）使用：支持过滤已问题目（excludeQuestionIds）。
 */
@Service
public class HybridRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);

    /** 每路召回条数。 */
    static final int CANDIDATES = 20;
    /** RRF 常数（论文与 Elasticsearch 推荐值 60）。 */
    static final int RRF_K = 60;
    /** topK 上限。 */
    public static final int MAX_TOP_K = 20;

    private final QuestionMapper questionMapper;
    private final VectorIndexService vectorIndexService;
    private final EmbeddingService embeddingService;

    public HybridRetriever(QuestionMapper questionMapper, VectorIndexService vectorIndexService,
                           EmbeddingService embeddingService) {
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.vectorIndexService = Objects.requireNonNull(vectorIndexService, "vectorIndexService");
        this.embeddingService = Objects.requireNonNull(embeddingService, "embeddingService");
    }

    /** 检索过滤条件（category/difficulty 可空）。 */
    public record Filters(String category, String difficulty) {

        public static Filters none() {
            return new Filters(null, null);
        }
    }

    /**
     * 一条融合命中：rrfScore 越大越相关；fullTextRank/vectorRank 为各路排名（1 起，未命中为 null）。
     */
    public record Hit(Long questionId, double rrfScore, Integer fullTextRank, Integer vectorRank) {
    }

    /**
     * 混合检索。
     *
     * @param queryText          检索文本（出题场景 = 岗位 + JD 摘要 + 简历要点）
     * @param filters            分类/难度过滤（可空）
     * @param excludeQuestionIds 排除的题目 ID（如本场已问）
     * @param topK               返回条数（1-20）
     */
    public List<Hit> retrieve(String queryText, Filters filters, Set<Long> excludeQuestionIds, int topK) {
        Objects.requireNonNull(queryText, "queryText");
        String text = queryText.trim();
        if (text.isEmpty()) {
            return List.of();
        }
        int k = Math.min(Math.max(topK, 1), MAX_TOP_K);
        Filters f = filters == null ? Filters.none() : filters;
        Set<Long> exclude = excludeQuestionIds == null ? Set.of() : excludeQuestionIds;

        // 全文路：相关度降序 → 排名 1..n
        TreeMap<Long, Integer> fullTextRanks = new TreeMap<>();
        try {
            List<FullTextHit> fullText = questionMapper.fullTextSearch(text, f.category(), f.difficulty(), CANDIDATES);
            int rank = 1;
            for (FullTextHit hit : fullText) {
                if (hit.getId() != null && !exclude.contains(hit.getId())) {
                    fullTextRanks.put(hit.getId(), rank++);
                }
            }
        } catch (RuntimeException e) {
            // 全文路失败（如建库早期 FT 索引异常）不阻断检索，仅剩向量路
            log.warn("full-text search failed, degrade to vector-only: {}", e.getMessage());
        }

        // 向量路：余弦降序 → 排名 1..n（索引为空/失败自动退化）
        Map<Long, Integer> vectorRanks = new HashMap<>();
        try {
            if (vectorIndexService.indexedCount() > 0) {
                float[] queryVector = embeddingService.embed(text);
                List<InMemoryVectorIndex.Hit> hits =
                        vectorIndexService.topK(queryVector, CANDIDATES + exclude.size(), exclude, f.category(), f.difficulty());
                int rank = 1;
                for (InMemoryVectorIndex.Hit hit : hits) {
                    if (!exclude.contains(hit.questionId())) {
                        vectorRanks.put(hit.questionId(), rank++);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("vector search failed, degrade to full-text-only: {}", e.getMessage());
        }

        // RRF 融合：score = Σ 1/(k + rank)
        Map<Long, Double> scores = new HashMap<>();
        fullTextRanks.forEach((id, rank) -> scores.merge(id, 1.0 / (RRF_K + rank), Double::sum));
        vectorRanks.forEach((id, rank) -> scores.merge(id, 1.0 / (RRF_K + rank), Double::sum));

        List<Hit> result = scores.entrySet().stream()
                .map(e -> new Hit(e.getKey(), e.getValue(),
                        fullTextRanks.get(e.getKey()), vectorRanks.get(e.getKey())))
                .sorted((a, b) -> Double.compare(b.rrfScore(), a.rrfScore()))
                .limit(k)
                .toList();
        log.debug("hybrid retrieve: queryChars={} fullText={} vector={} returned={}",
                text.length(), fullTextRanks.size(), vectorRanks.size(), result.size());
        return result;
    }
}
