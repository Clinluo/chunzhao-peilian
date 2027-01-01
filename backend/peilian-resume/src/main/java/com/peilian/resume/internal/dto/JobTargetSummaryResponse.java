package com.peilian.resume.internal.dto;

import java.time.LocalDateTime;

/**
 * GET /api/v1/job-targets 列表项：只给 JD 前 80 字摘要（jdPreview），完整 JD 见详情接口。
 */
public record JobTargetSummaryResponse(Long id, String title, String jdPreview, LocalDateTime createdAt) {
}
