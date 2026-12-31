package com.peilian.user.internal.dto;

/**
 * PATCH /api/v1/users/me 响应：{id, nickname}。
 */
public record NicknameResponse(Long id, String nickname) {
}
