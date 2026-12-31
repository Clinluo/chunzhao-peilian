-- ============================================================
-- V4__ai.sql  |  模块：peilian-ai
-- 表：prompt_templates（Prompt 版本）、llm_call_logs（AI 调用日志）
-- 说明：W1 仅建表；初始 Prompt 数据由 V7__seed_prompts.sql（W3）写入。
--       llm_call_logs 只存用量与耗时，不存 Prompt 正文与回答原文。
--       cost_micros：1 元 = 1,000,000 micros。
-- ============================================================

CREATE TABLE prompt_templates (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    code           VARCHAR(64)     NOT NULL COMMENT '模板编码',
    version        VARCHAR(32)     NOT NULL COMMENT '版本号，如 v1、20270115-1',
    scene          VARCHAR(32)     NOT NULL COMMENT 'RESUME_PARSE/RESUME_DIAG/Q_GEN/FOLLOWUP/REPORT/MODERATION/SUMMARY',
    content        MEDIUMTEXT      NOT NULL COMMENT '模板正文，变量占位用 {{name}}',
    variables_json JSON            NULL COMMENT '变量名与说明',
    status         VARCHAR(12)     NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / ACTIVE / ARCHIVED',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    activated_at   DATETIME(3)     NULL DEFAULT NULL COMMENT '启用时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_prompt_code_version (code, version),
    KEY idx_prompt_scene_status (scene, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Prompt 模板版本表';

CREATE TABLE llm_call_logs (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    trace_id          VARCHAR(64)     NOT NULL COMMENT '链路 ID',
    user_id           BIGINT UNSIGNED NULL DEFAULT NULL COMMENT '触发用户（系统任务可空）',
    session_id        BIGINT UNSIGNED NULL DEFAULT NULL COMMENT '关联面试会话（如有）',
    scene             VARCHAR(32)     NOT NULL COMMENT '调用场景（同 prompt_templates.scene）',
    provider          VARCHAR(64)     NOT NULL COMMENT '实际使用的供应商',
    model             VARCHAR(64)     NOT NULL COMMENT '实际使用的模型',
    prompt_version    VARCHAR(32)     NULL DEFAULT NULL COMMENT 'Prompt 版本',
    prompt_tokens     INT             NOT NULL DEFAULT 0 COMMENT '输入 token 数',
    completion_tokens INT             NOT NULL DEFAULT 0 COMMENT '输出 token 数',
    cost_micros       BIGINT          NOT NULL DEFAULT 0 COMMENT '成本（micros，1 元 = 1,000,000）',
    latency_ms        INT             NOT NULL DEFAULT 0 COMMENT '总耗时（毫秒）',
    first_token_ms    INT             NULL DEFAULT NULL COMMENT '流式首 token 耗时（毫秒）',
    success           TINYINT         NOT NULL DEFAULT 1 COMMENT '1 成功，0 失败',
    error_code        VARCHAR(32)     NULL DEFAULT NULL COMMENT '失败错误码',
    fallback_from     VARCHAR(32)     NULL DEFAULT NULL COMMENT '由哪个供应商降级而来',
    cache_hit         TINYINT         NOT NULL DEFAULT 0 COMMENT '语义缓存命中：1 是，0 否',
    created_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_llm_created (created_at),
    KEY idx_llm_user (user_id, created_at),
    KEY idx_llm_scene (scene, created_at),
    KEY idx_llm_session (session_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'AI 调用日志表';
