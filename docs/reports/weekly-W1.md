# W1 周复盘（2027-01-01）

> 周期：W1（01-01 ~ 01-07）　里程碑：M1 可注册 + 可传简历 → `v0.2.0`

## 完成项

- W1-01 ~ W1-09 全部完成，01-01 当天闭环，提前于 01-07 节点。
- 交付能力：统一响应/异常/脱敏 → 注册登录 JWT + refresh 轮换 → 每日配额（并发正确）→ 简历上传/去重/软删 → 异步解析（PDFBox/POI、Redis Stream、重试 3 次、死信、空闲认领、补偿重投、Mock 结构化抽取）→ Docker 生产部署、GitHub Actions CI、华为云上线 `v0.2.0`。
- 质量：全量单测 232 通过；`PEILIAN_IT=true` 集成测试 9/9；公网端到端（注册→登录→上传 DOCX→`PARSED`）通过；CI 在 `main` 连续绿。

## 偏差与问题

- 无进度偏差。计划外工作：GitHub 远端与 CI 首条流水线、服务器 SSH 加固（强密码 + 禁用密码登录）。
- 坑 1：国内服务器 `docker compose` 拉 MySQL/Redis 镜像卡住。→ `release.sh` 首次自动离线导入基础镜像，compose 全部 `pull_policy: never`。
- 坑 2：Windows Git Bash 下临时文件路径混用导致发布中断。→ 统一使用 Git Bash 的 `/tmp` 路径。
- 坑 3：集成测试需手动 `PEILIAN_IT=true` 触发，CI 未覆盖。→ 留待 W2-08 引入 Testcontainers，纳入 `mvn verify`。

## 下周调整（W2 → `v0.3.0`）

- 按 W2-01 ~ W2-08 推进：题库导入与混合检索、面试会话状态机、首题生成、目标岗位与简历诊断、限流、前端登录/上传页面。
- 优先把 Testcontainers 集成测试纳入 `mvn verify`，让 CI 覆盖 DB/Redis 路径。
- 风险关注：R01（进度，当前健康）、R12（春招时间冲突，W2 起保持每日 6h 节奏）。
