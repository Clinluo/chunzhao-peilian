package com.peilian.interview.internal.vector;

/**
 * 题目变更事件（QuestionService 发布，VectorIndexService 监听增量同步向量索引）。
 *
 * @param questionId    题目 ID
 * @param embeddingText 向量化文本（题干 + 标签；offline 事件为 null）
 * @param category      分类（向量路过滤用）
 * @param difficulty    难度
 * @param online        true=上线/更新（upsert），false=下线（remove）
 */
public record QuestionVectorEvent(Long questionId,
                                  String embeddingText,
                                  String category,
                                  String difficulty,
                                  boolean online) {

    public static QuestionVectorEvent upsert(Long questionId, String embeddingText,
                                             String category, String difficulty) {
        return new QuestionVectorEvent(questionId, embeddingText, category, difficulty, true);
    }

    public static QuestionVectorEvent remove(Long questionId) {
        return new QuestionVectorEvent(questionId, null, null, null, false);
    }
}
