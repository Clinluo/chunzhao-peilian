-- ============================================================
-- V2__resume.sql  |  模块：peilian-resume
-- 表：job_targets（目标岗位）、resumes（简历）、resume_diagnoses（简历诊断）
-- 约定：软删除用 deleted_at DATETIME(3) NULL；本脚本不使用 MySQL ENUM；
--       resumes.parsed_json / resume_diagnoses.result_json 为 JSON（内含 schemaVersion）。
-- ============================================================

CREATE TABLE job_targets (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '目标岗位 ID',
    user_id    BIGINT UNSIGNED NOT NULL COMMENT '归属用户 ID',
    title      VARCHAR(80)     NOT NULL COMMENT '岗位名，如 Java 后端开发',
    jd_text    TEXT            NOT NULL COMMENT 'JD 正文（应用层校验 30-5000 字）',
    created_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    deleted_at DATETIME(3)     NULL DEFAULT NULL COMMENT '软删除时间',
    PRIMARY KEY (id),
    KEY idx_job_targets_user (user_id, deleted_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '目标岗位表';

CREATE TABLE resumes (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '简历 ID',
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '归属用户 ID',
    file_name   VARCHAR(255)    NOT NULL COMMENT '原始文件名（仅展示，不参与存储路径）',
    storage_key VARCHAR(255)    NOT NULL COMMENT '存储键 {userId}/{uuid}.{ext}',
    file_hash   CHAR(64)        NOT NULL COMMENT '文件 SHA-256，用于同用户去重',
    file_size   INT UNSIGNED    NOT NULL COMMENT '文件字节数',
    parse_status VARCHAR(16)    NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PARSING / PARSED / FAILED',
    parse_error  VARCHAR(255)   NULL DEFAULT NULL COMMENT '面向用户的失败原因（不暴露堆栈）',
    parsed_json  JSON           NULL COMMENT '结构化档案（schemaVersion: 1）',
    masked_text  MEDIUMTEXT     NULL COMMENT '脱敏后的纯文本',
    created_at   DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at   DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    deleted_at   DATETIME(3)    NULL DEFAULT NULL COMMENT '软删除时间',
    PRIMARY KEY (id),
    KEY idx_resumes_user (user_id, deleted_at),
    UNIQUE KEY uk_resumes_user_hash (user_id, file_hash)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '简历表';

CREATE TABLE resume_diagnoses (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '诊断 ID',
    user_id       BIGINT UNSIGNED NOT NULL COMMENT '归属用户 ID',
    resume_id     BIGINT UNSIGNED NOT NULL COMMENT '被诊断简历 ID',
    job_target_id BIGINT UNSIGNED NOT NULL COMMENT '目标岗位 ID',
    status        VARCHAR(16)     NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / RUNNING / SUCCEEDED / FAILED',
    score         TINYINT UNSIGNED NULL DEFAULT NULL COMMENT '匹配分 0-100',
    result_json   JSON            NULL COMMENT '诊断结果（含 schemaVersion）',
    error_msg     VARCHAR(255)    NULL DEFAULT NULL COMMENT '失败原因',
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_diag_user (user_id, created_at),
    KEY idx_diag_resume (resume_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '简历诊断表';
