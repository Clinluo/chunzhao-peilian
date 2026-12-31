package com.peilian.user.internal.dto;

import com.peilian.user.api.QuotaSnapshot;

/**
 * GET /api/v1/users/me 响应（docs/04 2.1）。
 */
public record MeResponse(Long id, String email, String nickname, String role, QuotaSnapshot quota) {
}
