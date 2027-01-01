package com.peilian.resume.internal.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 发起诊断请求（docs/04 2.2，W2-05）。
 *
 * @param jobTargetId 目标岗位 ID（必填）
 */
public record DiagnosisCreateRequest(@NotNull Long jobTargetId) {
}
