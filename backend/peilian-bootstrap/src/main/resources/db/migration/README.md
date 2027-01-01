# Flyway 迁移目录

- 命名：`V<序号>__<模块>_<内容>.sql`，序号全局递增且只增不改（已合入 main 的脚本禁止修改）。
- 归属：脚本集中在本目录，但每张表在文件头注释标明所属模块（user/resume/interview/ai/community/admin）。
- 规划：V1 user、V2 resume、V3 interview、V4 ai、V5 community、V6 admin、V7 seed prompts、V8 seed questions（见 docs/03 第 5 节）。

## 当前进度

| 版本 | 文件 | 表 | 状态 |
|---|---|---|---|
| V1 | `V1__user.sql` | users, user_quota | ✅ W1-03 |
| V2 | `V2__resume.sql` | job_targets, resumes, resume_diagnoses | ✅ W1-03 |
| V3 | `V3__interview.sql` | questions, question_vectors, interview_sessions, interview_turns, interview_reports | ✅ W2-01 |
| V4 | `V4__ai.sql` | prompt_templates, llm_call_logs | ✅ W1-03（仅建表） |
| V5 | `V5__community.sql` | posts, comments, post_likes, content_reports, moderation_records | W5 |
| V6 | `V6__admin.sql` | audit_logs | ✅ W1-03 |
| V7 | `V7__seed_prompts.sql` | 初始 Prompt（ACTIVE v1） | W3 |
| V8 | `V8__seed_questions.sql` | 初始题库 102 题（由 `scripts/gen_seed_questions_sql.py` 从 `deploy/seed/questions-v1.jsonl` 生成） | ✅ W2-01 |

> 乱序说明：v0.2.0 的库已应用 V4/V6，W2-01 才补上按规划编号的 V3、V8，因此 local/prod 均开启
> `spring.flyway.out-of-order=true`（只补跑未应用的旧版本号脚本，已应用脚本的校验不受影响）。
> 之后新增迁移请继续使用递增版本号（V9、V10…），不要修改已有脚本。

## 约束

- 表结构与 `docs/03-数据模型设计.md` 第 3 节保持一致；改动表结构必须新增版本并同步更新文档。
- 不加外键，跨表引用一致性由应用层事务保证（模块化单体，便于后续拆库/归档）。
- 时间列统一 `DATETIME(3)`，默认 `CURRENT_TIMESTAMP(3)`，连接时区 `Asia/Shanghai`。
- 本地重置（仅 local）：停应用后重建库，再启动应用自动重放迁移；
  禁止在生产执行任何 `DROP`/`clean`（`application-prod.yml` 已设 `clean-disabled: true`）。
