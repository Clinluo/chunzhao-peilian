package com.peilian.user.api;

import java.security.Principal;

/**
 * 当前已认证用户（由 JWT 过滤器构造并放入 SecurityContext，principal 即本对象）。
 * 各模块控制器通过 {@code @AuthenticationPrincipal CurrentUser user} 获取，禁止自行解析 token。
 */
public record CurrentUser(Long id, String email, String nickname, String role) implements Principal {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ADMIN = "ADMIN";

    @Override
    public String getName() {
        return id == null ? null : id.toString();
    }

    public boolean isAdmin() {
        return ROLE_ADMIN.equals(role);
    }
}
