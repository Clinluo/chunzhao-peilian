package com.peilian.interview.internal.dto;

import com.peilian.interview.internal.vector.VectorIndexService;

/**
 * 向量索引全量重建结果（POST /admin/questions/reindex）。
 *
 * @param indexed 成功入索引的题目数
 * @param failed  embed 失败未入索引的题数（检索退化为全文，可重试 reindex）
 * @param tookMs  耗时（毫秒）
 * @param model   embedding 模型名
 * @param dim     向量维度
 */
public record QuestionReindexResult(int indexed, int failed, long tookMs, String model, int dim) {

    public static QuestionReindexResult of(VectorIndexService.ReindexResult result) {
        return new QuestionReindexResult(result.indexed(), result.failed(), result.tookMs(),
                result.model(), result.dim());
    }
}
