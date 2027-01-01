package com.peilian.interview.internal.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * PATCH /api/v1/admin/questions/{id}/status 请求体：1 上线，0 下线。
 */
public record QuestionStatusRequest(
        @NotNull(message = "status 不能为空")
        @Min(value = 0, message = "status 只能是 0（下线）或 1（上线）")
        @Max(value = 1, message = "status 只能是 0（下线）或 1（上线）")
        Integer status) {
}
