package com.peilian.resume.internal.dto;

import java.time.LocalDateTime;

/**
 * POST /api/v1/job-targets 成功响应（docs/04 2.2：{id, title, createdAt}）。
 */
public record JobTargetCreatedResponse(Long id, String title, LocalDateTime createdAt) {
}
