package com.peilian.user.api;

import java.time.LocalDateTime;

/**
 * 用户只读视图，供其他模块查询用户信息（避免跨模块直接查 users 表）。
 *
 * @param id        用户 ID
 * @param email     登录邮箱（小写）
 * @param nickname  昵称
 * @param role      USER / ADMIN
 * @param status    1 正常，0 禁用
 * @param createdAt 创建时间
 */
public record UserInfo(Long id, String email, String nickname, String role, int status, LocalDateTime createdAt) {

    public static final int STATUS_ACTIVE = 1;
    public static final int STATUS_DISABLED = 0;

    public boolean active() {
        return status == STATUS_ACTIVE;
    }

    public boolean isAdmin() {
        return CurrentUser.ROLE_ADMIN.equals(role);
    }
}
