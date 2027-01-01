# Backlog（Epic / Story）

> 状态：`TODO` 未开始 · `DOING` 进行中 · `DONE` 完成 · `CUT` 本期不做（顺延 Post-v1）。每周五更新。
> 「对应 WBS」见 [05-开发计划与排期.md](05-开发计划与排期.md)。当前版本：`v0.3.1`（2027-01-02，W2 补丁：简历解析记账 traceId 修复 + W2 文档；线上仍运行 `v0.2.0`，待服务器开机后发布 `v0.3.1`）。

## E0 工程基础与规范

| ID | Story | 对应 WBS | 状态 |
|---|---|---|---|
| E0-S1 | 多模块 Maven 骨架 + 父 POM 依赖管理 | 脚手架 | DONE |
| E0-S2 | 设计文档、ADR、开发计划、规范（11 份） | 脚手架 | DONE |
| E0-S3 | Git 初始化、hooks、忽略规则、环境变量样例、Compose | 脚手架 | DONE |
| E0-S4 | Spring Boot 配置完善（依赖、profile、线程池、logback、swagger） | W1-01 | DONE |
| E0-S5 | 统一响应/异常/traceId/幂等组件 | W1-02 | DONE |
| E0-S6 | CI：后端 test、前端 build、密钥扫描 | W1-08 | DONE（后端 test + 前端 build；密钥扫描以本地自查为主） |

## E1 账户与配额（用户拿到"身份和额度"）

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E1-S1 | 注册 / 登录 / 刷新 / 登出 | W1-04 | P0 | DONE |
| E1-S2 | 每日配额扣减、退回与展示（含并发正确） | W1-05 | P0 | DONE |
| E1-S3 | 接口限流（滑动窗口）与错误体 | W2-06 | P0 | DONE（Redis ZSET 滑动窗口 Lua + `@RateLimit` 三场景；429/10029 `data.reason=USER_RATE_LIMIT` + `Retry-After`，阈值可配，Redis 异常 fail-open；4 个真实 Redis IT） |
| E1-S4 | 编辑昵称 | W2-07 | P2 | DONE（`PATCH /api/v1/users/me` 已于 W1-05 实现；前端个人中心页属 W3+ 范围） |

## E2 简历与岗位（"输入我的材料"）

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E2-S1 | 上传简历（校验、去重、存储、软删） | W1-06 | P0 | DONE |
| E2-S2 | 异步解析为结构化档案（脱敏、重试、死信） | W1-07 | P0 | DONE（Mock 结构化抽取；真实模型在 W3 接入） |
| E2-S3 | 目标岗位 CRUD | W2-05 | P0 | DONE（W2-01 提前完成：POST/GET/GET{id}/DELETE `/job-targets`，含归属 404 与软删） |
| E2-S4 | 简历- JD 诊断（匹配分/缺失技能/5 条改写） | W2-05 | P0 | DONE（`POST /resumes/{id}/diagnoses`（Idempotency-Key 幂等，202 PENDING）+ `GET /diagnoses/{id}` 轮询；stream:resume-diag Worker 消费，MockDiagnosisGenerator 规则出合规 JSON（技能交集/差集评分 + 恰好 5 条建议）；Schema 不合规修复重试 1 次仍失败置 FAILED 并退配额；校验简历 PARSED 409/越权 404/配额 20029；llm_call_logs 带 trace_id 与 user_id） |

## E3 题库与检索

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E3-S1 | 题库表 + 题目 CRUD + 上下线 | W2-01 | P0 | DONE（V3 五表、`/admin/questions` CRUD + 上下线、JUnit 与真实 MySQL 集成测试） |
| E3-S2 | JSONL 批量导入与错误明细 | W2-01 | P1 | DONE（multipart 导入，`{imported,failed,errors[{line,message}]}`；种子题库 102 题入 `deploy/seed/questions-v1.jsonl` 并由 V8 迁移入库） |
| E3-S3 | 向量化 + 内存索引 + 全文检索 + RRF 混合检索 | W2-03 | P0 | DONE（MockEmbeddingService 字符 ngram 哈希确定性向量；question_vectors float32 小端落库；InMemoryVectorIndex 余弦 TopK；MATCH AGAINST ngram 全文路；HybridRetriever RRF(k=60) 融合、exclude/filter、任一路失败退化；IT 20 条用例 Top3 命中 20/20 ≥ 15 达标） |
| E3-S4 | 后台"重建索引" | W2-03 | P1 | DONE（`POST /admin/questions/reindex` → `{indexed, failed, tookMs, model, dim}`；启动 @PostConstruct 加载 DB 向量、model/dim 不匹配自动重算；题目创建/编辑/上下线/导入事件增量同步） |

## E4 模拟面试与流式（核心卖点）

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E4-S1 | 创建会话 + 首题生成 + 进行中拦截 + 幂等 | W2-04 | P0 | DONE（`POST /api/v1/interviews` + Idempotency-Key：幂等重放/10009 复用/40009 拦截（带 existingSessionId）/20029 配额/SessionStateMachine 乐观锁 40010；FirstQuestionGenerator 检索+Q_GEN，Mock 非 JSON 输出降级用检索 Top1；并发 5 次创建仅 1 成功（Redis 创建锁 + 事务回滚退配额）） |
| E4-S2 | 提交回答 → 预建下一题 → 入队 | W3-03 | P0 | TODO |
| E4-S3 | 流式生成 Worker + Redis Stream 缓冲 + SSE 回放/续传 | W3-03 | P0 | TODO |
| E4-S4 | 追问策略（规则判定 + 深度上限 2） | W3-04 | P0 | TODO |
| E4-S5 | 会话空闲超时关闭（延迟队列） | W3-03 | P1 | TODO |
| E4-S6 | 放弃面试 / 历史记录 | W4-06 | P1 | TODO |

## E5 报告与可信评测

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E5-S1 | 结束面试 → 异步报告 → Schema/证据校验 → 失败可重试 | W3-05 | P0 | TODO |
| E5-S2 | 150 条标注集 + 标注手册 + 一致性脚本 | W3-07 / W4-01 | P0 | TODO |
| E5-S3 | 评测迭代两轮，测试集达标 | W4-02 | P0 | TODO |
| E5-S4 | 注入防护 + 20 条对抗集 + 拦截率报告 | W4-03 | P0 | TODO |
| E5-S5 | 终版评测报告（基线 vs 终版） | W6-03 | P0 | TODO |

## E6 AI 网关

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E6-S1 | Provider SPI + Mock + 真实 OpenAI 兼容（同步/流式） | W2-02 / W3-01 | P0 | 半完成：SPI+Mock+记账 W2-02 ✅，真实 Provider W3-01 |
| E6-S2 | 场景路由、主备降级、熔断、超时 | W3-02 | P0 | TODO |
| E6-S3 | Prompt 版本注册/渲染/缓存 + 后管热更 | W2-02 / W5-03 | P0 | 半完成：读库渲染缓存 W2-02 ✅，后管热更 W5-03 |
| E6-S4 | 成本记账、日预算/单场上限、降级标注 | W3-02 | P0 | TODO |
| E6-S5 | 语义缓存与提示词压缩 | W4-04 | P1 | TODO |

## E7 面经社区

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E7-S1 | 列表（筛选/搜索）+ 详情 + 浏览量 | W5-01 | P0 | TODO |
| E7-S2 | 发帖 + 评论 + 点赞（幂等计数） | W5-01 | P0 | TODO |
| E7-S3 | 机审（敏感词 + 轻量模型）+ 自动发布/人工队列 | W5-01 | P0 | TODO |
| E7-S4 | 举报与阈值自动隐藏 | W5-01 | P1 | TODO |

## E8 管理后台

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E8-S1 | 帖子审核、举报处理、审计日志 | W5-02 | P0 | TODO |
| E8-S2 | 用户启停/调额、看板统计 | W5-02 | P1 | TODO |
| E8-S3 | Prompt 版本新建/激活/回滚 | W5-03 | P0 | TODO |
| E8-S4 | 前端管理端页面（5 页） | W5-04 | P0 | TODO |

## E9 运维、内测与复盘

| ID | Story | 对应 WBS | 优先级 | 状态 |
|---|---|---|---|---|
| E9-S1 | 部署脚本、Nginx、HTTPS、发布/回滚 | W1-08 | P0 | DOING（Docker 部署、Nginx、发布/回滚已完成并上线 `v0.2.0`；HTTPS 待域名） |
| E9-S2 | 监控看板（3 块）与告警（4 条） | W4-05 | P0 | TODO |
| E9-S3 | 压测（k6）初测与终测、性能报告 | W4-07 / W5-05 | P0 | TODO |
| E9-S4 | 备份恢复演练 | W5-05 | P0 | TODO |
| E9-S5 | 内测招募 30 人、反馈收集、问卷 | W5-06 | P0 | TODO |
| E9-S6 | 复盘文章、演示视频、简历定稿 | W6-04 / W6-05 | P0 | TODO |

## Post-v1 / CUT 池（本期明确不做，想法先记这里）

| ID | 想法 | 备注 |
|---|---|---|
| P-1 | 语音面试（ASR/TTS） | v1 后评估成本 |
| P-2 | 微信小程序 | API 已兼容，仅需前端 |
| P-3 | 简历自动生成/排版 | 与"练习"定位冲突，慎做 |
| P-4 | 面试录音回放与口语分析 | 依赖语音 |
| P-5 | 题目爬虫/面经导入 | 合规风险，v1 不碰 |
| P-6 | 多租户/团队版 | 有真实需求再做 |
| P-7 | 向量库替换（pgvector/Qdrant） | 题库 > 2 万时 |

## 当前阻塞与决策记录

- 2026-12-31：项目命名 `chunzhao-peilian`，仓库内模块前缀 `peilian`；JDK 固定 17（本机默认 25，需显式 `JAVA_HOME`）。
- 2027-01-01：W1 完成并发布 `v0.2.0`；周复盘见 `docs/reports/weekly-W1.md`。
- 2027-01-01：镜像发布方式定为「本机构建 → `docker save | gzip` 上传 → 服务器 `docker load`」；因国内拉取 Docker Hub 不稳定，`release.sh` 首次自动离线导入 `mysql:8.0` / `redis:7-alpine` 基础镜像，compose 全部 `pull_policy: never`。
- 2027-01-01：服务器为华为云 ECS 2C4G（北京四，`114.116.207.127`），部署于 `/opt/peilian`；暂无域名，先用 HTTP + IP，HTTPS 待域名就绪（E9-S1 保持 DOING）。
- 2027-01-01：服务器 SSH 已加固（仅公钥登录、禁用密码、root 强密码存本机 `.secrets/`）。
- 待定（W2 前）：主备 LLM 供应商选型与 API Key（计划 DeepSeek + 通义，W3-01 前确定即可）。
- 2027-01-01（W2-01）：v0.2.0 线上库已应用 V4/V6，W2-01 按规划补 V3/V8 的编号小于 6，Flyway 开启 `out-of-order=true`（local/prod），已应用脚本校验不变。
- 2027-01-01（W2-01）：题库初始 102 题（11 个分类；EASY 25 / NORMAL 68 / HARD 9）以 JSONL 为唯一数据源，`scripts/gen_seed_questions_sql.py` 生成 V8；管理端也支持同格式导入。**华为云服务器保持关机，W2 开发与测试均在本机完成，暂不需要开机。**
- 2027-01-01（W2-08）：W2 全部完成并打附注 tag `v0.3.0`（459 单测 + 42 IT 全绿、CI 双流水线绿）；周复盘见 `docs/reports/weekly-W2.md`，逐项记录见 `docs/reports/W2-工作文档.md`。Testcontainers 纳入 `mvn verify`/CI，双模式兼容本机 `PEILIAN_IT=true`。
- 2027-01-01（W2-08）：`v0.3.0` 尚未上线，服务器开机后执行 `DEPLOY_HOST=114.116.207.127 SKIP_BUILD=1 bash deploy/scripts/release.sh v0.3.0` 发布（若本机未构建过该 tag 镜像则去掉 `SKIP_BUILD=1`）。
- 2027-01-02（W2-09）：回归复测发现并修复简历解析链路 AI 记账静默失败（Worker 线程无 MDC 导致 `trace_id` 为 null，`llm_call_logs` 被旁路保护吞掉），提交 `20764c5`；重写 W2 工作文档并新增 W2 技术手册（`8ea4599`）；打补丁 tag `v0.3.1` 作为发布候选。发布命令改为 `DEPLOY_HOST=114.116.207.127 bash deploy/scripts/release.sh v0.3.1`（替代 `v0.3.0`，含记账修复）。
