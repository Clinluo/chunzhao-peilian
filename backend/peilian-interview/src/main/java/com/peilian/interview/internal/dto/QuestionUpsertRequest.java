package com.peilian.interview.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 新建/编辑题目请求（POST /api/v1/admin/questions、PUT /api/v1/admin/questions/{id}），
 * 同时也作为 JSONL 导入每行的字段结构（导入时不做 Bean Validation，由 Service 统一校验）。
 *
 * <p>字段取值范围：
 * <ul>
 *   <li>positionTag：可选，默认 JAVA_BACKEND，最长 32；</li>
 *   <li>category：必填，见 {@link com.peilian.interview.internal.model.QuestionCategory}；</li>
 *   <li>difficulty：必填，见 {@link com.peilian.interview.internal.model.Difficulty}；</li>
 *   <li>stem：必填，≤ 2000 字符；referenceAnswer：必填，≤ 20000 字符；</li>
 *   <li>tags：可选，中英文逗号分隔，归一化后 ≤ 255 字符；</li>
 *   <li>rubricPoints：可选，最多 10 条，每条 ≤ 200 字符（存入 questions.rubric_json）。</li>
 * </ul>
 */
public record QuestionUpsertRequest(
        @Size(max = 32, message = "positionTag 最长 32 个字符")
        String positionTag,

        @NotBlank(message = "category 不能为空")
        @Size(max = 32, message = "category 最长 32 个字符")
        String category,

        @NotBlank(message = "difficulty 不能为空")
        @Size(max = 8, message = "difficulty 最长 8 个字符")
        String difficulty,

        @NotBlank(message = "stem 不能为空")
        @Size(max = 2000, message = "stem 最长 2000 个字符")
        String stem,

        @NotBlank(message = "referenceAnswer 不能为空")
        @Size(max = 20000, message = "referenceAnswer 最长 20000 个字符")
        String referenceAnswer,

        @Size(max = 255, message = "tags 最长 255 个字符")
        String tags,

        @Size(max = 10, message = "rubricPoints 最多 10 条")
        List<@NotBlank(message = "rubricPoints 不能包含空要点")
             @Size(max = 200, message = "单个 rubricPoints 最长 200 个字符") String> rubricPoints) {
}
