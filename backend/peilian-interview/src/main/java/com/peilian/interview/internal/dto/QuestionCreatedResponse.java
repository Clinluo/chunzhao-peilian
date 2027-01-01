package com.peilian.interview.internal.dto;

/**
 * POST /api/v1/admin/questions 成功响应：仅返回新建题目 ID。
 */
public record QuestionCreatedResponse(Long id) {
}
