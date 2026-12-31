package com.peilian.user.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登录请求（POST /api/v1/auth/login）。登录不校验密码强度，只限制长度上限。
 */
public record LoginRequest(
        @NotBlank(message = "邮箱不能为空")
        @Size(max = 128, message = "邮箱长度不能超过 128")
        String email,

        @NotBlank(message = "密码不能为空")
        @Size(max = 128, message = "密码长度不能超过 128")
        String password
) {
}
