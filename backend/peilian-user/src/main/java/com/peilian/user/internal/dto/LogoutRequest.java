package com.peilian.user.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登出请求（POST /api/v1/auth/logout）：携带要吊销的 refreshToken。
 */
public record LogoutRequest(
        @NotBlank(message = "refreshToken 不能为空")
        @Size(max = 512, message = "refreshToken 过长")
        String refreshToken
) {
}
