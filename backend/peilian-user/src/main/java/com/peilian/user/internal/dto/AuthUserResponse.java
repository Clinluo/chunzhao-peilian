package com.peilian.user.internal.dto;

/**
 * 令牌响应中的用户摘要（不含邮箱等敏感信息）。
 */
public record AuthUserResponse(Long id, String nickname, String role) {
}
