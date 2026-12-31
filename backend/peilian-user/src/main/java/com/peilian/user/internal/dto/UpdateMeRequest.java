package com.peilian.user.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * PATCH /api/v1/users/me 请求体：仅允许修改昵称。
 */
public record UpdateMeRequest(
        @NotBlank(message = "昵称不能为空")
        @Size(max = 40, message = "昵称最多 40 个字符")
        String nickname) {
}
