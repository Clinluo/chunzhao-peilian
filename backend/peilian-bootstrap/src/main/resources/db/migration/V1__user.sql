-- ============================================================
-- V1__user.sql  |  模块：peilian-user
-- 表：users（用户）、user_quota（每日配额）
-- 约定：主键 BIGINT UNSIGNED AUTO_INCREMENT；时间 DATETIME(3) 存 Asia/Shanghai 本地时间；
--       枚举用 VARCHAR；不使用外键，跨表一致性由应用层保证（见 docs/03）。
-- 已合入 main 的脚本禁止修改，改表只能追加新版本。
-- ============================================================

CREATE TABLE users (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '用户 ID',
    email         VARCHAR(128)    NOT NULL COMMENT '登录邮箱（应用层小写归一化）',
    password_hash VARCHAR(100)    NOT NULL COMMENT 'BCrypt 哈希',
    nickname      VARCHAR(40)     NOT NULL COMMENT '昵称',
    role          VARCHAR(16)     NOT NULL DEFAULT 'USER' COMMENT '角色：USER / ADMIN',
    status        TINYINT         NOT NULL DEFAULT 1 COMMENT '1 正常，0 禁用',
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '用户表';

CREATE TABLE user_quota (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id        BIGINT UNSIGNED NOT NULL COMMENT '用户 ID',
    usage_date     DATE            NOT NULL COMMENT '用量自然日（Asia/Shanghai）',
    interview_used INT             NOT NULL DEFAULT 0 COMMENT '当日已用面试场次',
    diag_used      INT             NOT NULL DEFAULT 0 COMMENT '当日已用简历诊断次数',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_quota_user_date (user_id, usage_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '用户每日配额表';
