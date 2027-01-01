package com.peilian.interview.internal.vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 内存向量索引（docs/06 第 5 节步骤 4）：ConcurrentHashMap 保存向量与分类元数据，
 * 暴力遍历计算余弦相似度取 TopK（题库规模 ≤ 1 万，O(n) 足够）。
 * 线程安全：所有写操作基于 ConcurrentHashMap 原子替换。
 */
public class InMemoryVectorIndex {

    /** 与向量一起缓存的题目元数据（向量路按 category/difficulty 过滤用，不查库）。 */
    public record Meta(String category, String difficulty) {
    }

    /** 一条向量命中（余弦相似度，范围 [-1, 1]，归一化向量下为 [0, 1]）。 */
    public record Hit(Long questionId, double cosine) {
    }

    /** 索引条目（replaceAll 全量重建用）。 */
    public record Entry(Long questionId, float[] vector, Meta meta) {
    }

    private final Map<Long, float[]> vectors = new ConcurrentHashMap<>();
    private final Map<Long, Meta> metas = new ConcurrentHashMap<>();

    /** 全量替换（启动加载 / reindex 用）。 */
    public void replaceAll(Collection<Entry> entries) {
        vectors.clear();
        metas.clear();
        for (Entry entry : entries) {
            Objects.requireNonNull(entry.questionId());
            Objects.requireNonNull(entry.vector());
            vectors.put(entry.questionId(), entry.vector().clone());
            metas.put(entry.questionId(), entry.meta() == null ? new Meta(null, null) : entry.meta());
        }
    }

    public void upsert(Long questionId, float[] vector, Meta meta) {
        Objects.requireNonNull(questionId, "questionId");
        Objects.requireNonNull(vector, "vector");
        vectors.put(questionId, vector.clone());
        metas.put(questionId, meta == null ? new Meta(null, null) : meta);
    }

    public void remove(Long questionId) {
        vectors.remove(questionId);
        metas.remove(questionId);
    }

    public int size() {
        return vectors.size();
    }

    public boolean contains(Long questionId) {
        return vectors.containsKey(questionId);
    }

    /**
     * 余弦 TopK。
     *
     * @param excludeIds 排除的题目 ID（可空）
     * @param metaFilter 元数据过滤（可空；null 不过滤）
     * @return 余弦相似度降序，最多 k 条
     */
    public List<Hit> topK(float[] query, int k, Set<Long> excludeIds, Predicate<Meta> metaFilter) {
        if (query == null || k <= 0) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        for (Map.Entry<Long, float[]> e : vectors.entrySet()) {
            if (excludeIds != null && excludeIds.contains(e.getKey())) {
                continue;
            }
            if (metaFilter != null && !metaFilter.test(metas.getOrDefault(e.getKey(), new Meta(null, null)))) {
                continue;
            }
            hits.add(new Hit(e.getKey(), cosine(query, e.getValue())));
        }
        hits.sort((a, b) -> Double.compare(b.cosine(), a.cosine()));
        return hits.size() <= k ? hits : hits.subList(0, k);
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length && i < b.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
