package com.peilian.resume.internal.dto;

import java.time.LocalDateTime;

/**
 * GET /api/v1/resumes 列表摘要（docs/04 2.2：id、fileName、parseStatus、createdAt）。
 */
public record ResumeSummaryResponse(Long id, String fileName, String parseStatus, LocalDateTime createdAt) {
}
