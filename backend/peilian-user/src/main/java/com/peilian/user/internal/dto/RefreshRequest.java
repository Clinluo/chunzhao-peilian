package com.peilian.user.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 刷新令牌请求（POST /api/v1/auth/refresh）。
 */
public record RefreshRequest(
        @NotBlank(message = "refreshToken 不能为空")
        @Size(max = 512, message = "refreshToken 过长")
        String refreshToken
) {
}
