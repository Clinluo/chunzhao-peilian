package com.peilian.interview.internal.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 创建面试会话请求（docs/04 2.3，W2-04）。
 * 请求头必须携带 {@code Idempotency-Key}（UUID，≤64 字符），由控制器校验后传入服务层。
 *
 * @param resumeId    简历 ID（须本人且 PARSED）
 * @param jobTargetId 目标岗位 ID（须本人未删除）
 * @param difficulty  EASY/NORMAL/HARD（空默认 NORMAL）
 * @param company     目标公司（可选，≤64 字）
 */
public record InterviewCreateRequest(
        @NotNull(message = "resumeId 不能为空") Long resumeId,
        @NotNull(message = "jobTargetId 不能为空") Long jobTargetId,
        String difficulty,
        String company) {
}
