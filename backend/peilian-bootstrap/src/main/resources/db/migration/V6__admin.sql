-- ============================================================
-- V6__admin.sql  |  模块：peilian-admin
-- 表：audit_logs（管理端操作审计）
-- 说明：detail_json 只存变更摘要，不得含密码、简历原文等敏感内容。
-- ============================================================

CREATE TABLE audit_logs (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    operator_id BIGINT UNSIGNED NOT NULL COMMENT '操作人用户 ID',
    action      VARCHAR(64)     NOT NULL COMMENT '动作编码，如 QUESTION_PUBLISH / POST_REJECT / USER_DISABLE',
    target_type VARCHAR(32)     NOT NULL COMMENT '目标类型',
    target_id   VARCHAR(64)     NOT NULL COMMENT '目标 ID',
    detail_json JSON            NULL COMMENT '变更摘要（不含敏感原文）',
    ip          VARCHAR(45)     NULL DEFAULT NULL COMMENT '操作来源 IP（兼容 IPv6）',
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_audit_operator (operator_id, created_at),
    KEY idx_audit_action (action, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '管理端审计日志表';
