package com.peilian.user.internal.dto;

/**
 * 登录 / 刷新令牌响应（docs/04 2.1）。
 *
 * @param accessToken  JWT Access Token
 * @param refreshToken 不透明 Refresh Token（轮换、存 Redis 白名单）
 * @param tokenType    固定 "Bearer"
 * @param expiresIn    accessToken 有效秒数
 * @param user         用户摘要
 */
public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        AuthUserResponse user
) {
    public static final String BEARER = "Bearer";

    public static TokenResponse of(String accessToken, String refreshToken, long expiresIn, Long userId,
                                   String nickname, String role) {
        return new TokenResponse(accessToken, refreshToken, BEARER, expiresIn,
                new AuthUserResponse(userId, nickname, role));
    }
}
