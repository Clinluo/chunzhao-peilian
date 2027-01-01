-- ============================================================
-- V3__interview.sql  |  模块：peilian-interview
-- 表：questions（题库）、question_vectors（题目向量）、interview_sessions（面试会话）、
--     interview_turns（会话回合）、interview_reports（评估报告）
-- 约定：软删除仅用于保留追溯的表（本模块 5 张表均不做软删，会话/回合/报告随用户数据保留期限管理）；
--       枚举用 VARCHAR 存英文常量，不用 MySQL ENUM；时间列统一 DATETIME(3) Asia/Shanghai 本地时间；
--       不加外键，跨表一致性由应用层事务与条件更新保证；索引命名见 docs/03 第 1 节。
-- ============================================================

CREATE TABLE questions (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '题目 ID',
    position_tag     VARCHAR(32)     NOT NULL DEFAULT 'JAVA_BACKEND' COMMENT '岗位标签，v1 固定 JAVA_BACKEND',
    category         VARCHAR(32)     NOT NULL COMMENT 'JAVA_BASIC/JVM/CONCURRENCY/MYSQL/REDIS/MQ/NETWORK/OS/SPRING/PROJECT/HR',
    difficulty       VARCHAR(8)      NOT NULL COMMENT 'EASY / NORMAL / HARD',
    stem             TEXT            NOT NULL COMMENT '题干',
    reference_answer MEDIUMTEXT      NOT NULL COMMENT '参考要点',
    rubric_json      JSON            NULL DEFAULT NULL COMMENT '该题关键得分点 {"points":["..."]}',
    tags             VARCHAR(255)    NOT NULL DEFAULT '' COMMENT '逗号分隔标签，供全文检索',
    source           VARCHAR(32)     NOT NULL DEFAULT 'SEED' COMMENT 'SEED / IMPORT / ADMIN',
    status           TINYINT         NOT NULL DEFAULT 1 COMMENT '1 上线，0 下线',
    created_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_questions_filter (position_tag, status, difficulty, category),
    FULLTEXT KEY ft_questions_text (stem, tags) WITH PARSER ngram
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '题库表';

CREATE TABLE question_vectors (
    question_id BIGINT UNSIGNED NOT NULL COMMENT '题目 ID（与 questions.id 一一对应）',
    model       VARCHAR(64)     NOT NULL COMMENT 'embedding 模型名',
    dim         INT             NOT NULL COMMENT '向量维度',
    vector      VARBINARY(8192) NOT NULL COMMENT 'float32 小端数组，dim * 4 字节',
    updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (question_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '题目向量表';

CREATE TABLE interview_sessions (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '会话 ID',
    user_id        BIGINT UNSIGNED NOT NULL COMMENT '归属用户 ID',
    resume_id      BIGINT UNSIGNED NOT NULL COMMENT '使用的简历 ID',
    job_target_id  BIGINT UNSIGNED NOT NULL COMMENT '目标岗位 ID',
    position       VARCHAR(64)     NOT NULL COMMENT '冗余岗位名（展示/统计用）',
    company        VARCHAR(64)     NULL DEFAULT NULL COMMENT '目标公司（可选）',
    difficulty     VARCHAR(8)      NOT NULL DEFAULT 'NORMAL' COMMENT 'EASY / NORMAL / HARD',
    mode           VARCHAR(8)      NOT NULL DEFAULT 'TEXT' COMMENT 'v1 固定 TEXT',
    status         VARCHAR(24)     NOT NULL DEFAULT 'CREATED' COMMENT 'CREATED/IN_PROGRESS/REPORT_GENERATING/FINISHED/ABORTED/TIMEOUT_CLOSED/REPORT_FAILED',
    current_seq    INT             NOT NULL DEFAULT 0 COMMENT '已就绪的最大回合序号',
    question_count INT             NOT NULL DEFAULT 8 COMMENT '计划题量（8-10）',
    asked_count    INT             NOT NULL DEFAULT 0 COMMENT '已出题数（不含追问）',
    total_score    INT             NULL DEFAULT NULL COMMENT '报告总分 0-100',
    version        INT             NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    started_at     DATETIME(3)     NULL DEFAULT NULL COMMENT '进入 IN_PROGRESS 的时间',
    last_active_at DATETIME(3)     NULL DEFAULT NULL COMMENT '最近活动时间（超时判断依据）',
    ended_at       DATETIME(3)     NULL DEFAULT NULL COMMENT '结束时间',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_sessions_user (user_id, status, created_at),
    KEY idx_sessions_active (status, last_active_at),
    KEY idx_sessions_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '面试会话表';

CREATE TABLE interview_turns (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '回合 ID',
    session_id        BIGINT UNSIGNED NOT NULL COMMENT '所属会话 ID',
    seq               INT             NOT NULL COMMENT '会话内自增序号（从 1 开始）',
    type              VARCHAR(12)     NOT NULL COMMENT 'QUESTION / FOLLOWUP / ANSWER / SYSTEM',
    question_id       BIGINT UNSIGNED NULL DEFAULT NULL COMMENT '引用的题库题目（追问可为空）',
    parent_turn_id    BIGINT UNSIGNED NULL DEFAULT NULL COMMENT '追问问的是哪条回答',
    status            VARCHAR(12)     NOT NULL DEFAULT 'GENERATING' COMMENT 'GENERATING / READY / FAILED',
    content           MEDIUMTEXT      NOT NULL COMMENT '题目文本或回答原文（预建回合为空串）',
    meta_json         JSON            NULL DEFAULT NULL COMMENT '{rubricPoints[],degraded,mock,finishReason,followUpDepth}',
    prompt_tokens     INT             NULL DEFAULT NULL COMMENT '输入 token 数（AI 网关回填）',
    completion_tokens INT             NULL DEFAULT NULL COMMENT '输出 token 数（AI 网关回填）',
    latency_ms        INT             NULL DEFAULT NULL COMMENT '生成耗时（毫秒）',
    created_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_turns_session_seq (session_id, seq),
    KEY idx_turns_session (session_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '面试会话回合表';

CREATE TABLE interview_reports (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '报告 ID',
    session_id       BIGINT UNSIGNED NOT NULL COMMENT '会话 ID（一会话一报告）',
    user_id          BIGINT UNSIGNED NOT NULL COMMENT '冗余用户 ID，便于按用户查',
    overall_score    INT             NOT NULL COMMENT '总分 0-100',
    grade            VARCHAR(2)      NOT NULL COMMENT 'A / B / C / D',
    dimensions_json  JSON            NOT NULL COMMENT '五维评分 [{key,name,weight,score,evidence[],comment}]',
    strengths_json   JSON            NOT NULL COMMENT '亮点 [{point,evidence}]，≥2',
    improvements_json JSON           NOT NULL COMMENT '改进项 [{problem,evidence,suggestion}]，≥2',
    study_plan_json  JSON            NOT NULL COMMENT '7 天计划 [{day,topic,action}]，3 项',
    reference_json   JSON            NOT NULL COMMENT '逐题参考要点 [{turnId,question,keyPoints[]}]',
    model            VARCHAR(64)     NOT NULL COMMENT '生成所用模型',
    prompt_version   VARCHAR(32)     NOT NULL COMMENT 'Prompt 版本',
    rubric_version   VARCHAR(32)     NOT NULL COMMENT '评分标准版本',
    created_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_reports_session (session_id),
    KEY idx_reports_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '面试评估报告表';
