package com.peilian.interview.internal.dto;

/**
 * PATCH /api/v1/admin/questions/{id}/status 成功响应。
 */
public record QuestionStatusResponse(Long id, int status) {
}
