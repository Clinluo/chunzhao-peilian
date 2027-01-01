package com.peilian.interview.internal.dto;

import java.time.LocalDateTime;

/**
 * GET /api/v1/admin/questions 列表项（不含 referenceAnswer / rubricPoints，避免列表过重）。
 */
public record QuestionSummaryResponse(
        Long id,
        String positionTag,
        String category,
        String difficulty,
        String stem,
        String tags,
        int status,
        String source,
        LocalDateTime updatedAt) {
}
