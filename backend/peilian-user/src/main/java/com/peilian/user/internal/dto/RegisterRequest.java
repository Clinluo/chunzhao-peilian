package com.peilian.user.internal.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 注册请求（POST /api/v1/auth/register）。
 * 密码规则：8-72 位且同时包含字母与数字；业务层另校验 UTF-8 字节数不超过 72（BCrypt 上限）。
 */
public record RegisterRequest(
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱长度不能超过 128")
        String email,

        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 72, message = "密码长度需为 8-72 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).*$", message = "密码需同时包含字母和数字")
        String password,

        @NotBlank(message = "昵称不能为空")
        @Size(max = 40, message = "昵称长度不能超过 40")
        String nickname
) {
}
