package com.peilian.user.internal.dto;

/**
 * 注册响应：仅返回用户 ID（Long 由 Jackson 序列化为字符串）。
 */
public record RegisterResponse(Long userId) {
}
