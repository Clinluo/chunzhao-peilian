package com.peilian.interview.internal.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * GET /api/v1/admin/questions/{id} 与 PUT 更新后的题目详情（含参考答案与得分点）。
 */
public record QuestionDetailResponse(
        Long id,
        String positionTag,
        String category,
        String difficulty,
        String stem,
        String referenceAnswer,
        List<String> rubricPoints,
        String tags,
        String source,
        int status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
