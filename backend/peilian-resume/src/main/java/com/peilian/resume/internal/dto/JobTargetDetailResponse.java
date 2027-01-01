package com.peilian.resume.internal.dto;

import java.time.LocalDateTime;

/**
 * GET /api/v1/job-targets/{id} 详情：含完整 JD 正文。
 */
public record JobTargetDetailResponse(Long id, String title, String jdText,
                                      LocalDateTime createdAt, LocalDateTime updatedAt) {
}
