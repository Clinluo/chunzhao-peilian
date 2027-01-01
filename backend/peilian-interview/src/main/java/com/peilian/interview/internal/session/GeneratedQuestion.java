package com.peilian.interview.internal.session;

/**
 * 首题生成结果（W2-04）。
 *
 * @param sourceQuestionId 选题来源的题库题目 ID（AI 改编或退化直用时都是检索 Top1，追问可关联出处）
 * @param content          题目文本（AI 生成或退化用题干）
 * @param degraded         是否降级（AI 输出不可解析时直接用检索 Top1 题干）
 * @param mock             是否 Mock 供应商产出
 * @param provider         实际供应商（mock / deepseek / ...）
 * @param model            实际模型
 * @param candidates       检索到的候选题目数
 */
public record GeneratedQuestion(Long sourceQuestionId,
                                String content,
                                boolean degraded,
                                boolean mock,
                                String provider,
                                String model,
                                int candidates) {
}
