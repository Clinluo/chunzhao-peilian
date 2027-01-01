# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 与 [SemVer](https://semver.org/lang/zh-CN/)。

## [0.3.1] - 2027-01-02

### Fixed
- W2-09 简历解析链路 AI 记账静默失败（`20764c5`）：`ResumeParseProcessor` 在 Worker 线程（无 HTTP 请求上下文、无 MDC）构造 `ChatCommand` 时 `traceId` 为 `null`，导致 `llm_call_logs.trace_id` 违反非空约束，而 `CostLedger` 的旁路保护只打 WARN——记账整行丢失却不影响主流程，单测/IT 也因未断言该表而漏检。修复：`process()` 入口用 `TraceIdHolder.currentOrEmpty()` 判空，为空时生成 UUID 写入 MDC 并以 `ownsTrace` 标记归属、`finally` 只清理自建 traceId（避免清理调用方上下文）；`extractProfile` 的首次调用与修复重试两处 `ChatCommand` 均显式传入 traceId。测试：`ResumeParseProcessorTest` 断言 `cmd.traceId()` 非空且处理后 MDC 已清空，`ResumeParseIntegrationTest` 断言 `llm_call_logs` 落 1 条 `RESUME_PARSE` 且 `trace_id` 非空；全量 514 用例（472 单测 + 42 IT）全绿、surefire 中该告警 0 条

### Changed
- docs：新建 `docs/reports/W2-技术手册.md`（零基础详解版，五部分 30 章 + 附录 A~F + 综合实战与自测：检索/向量/RRF、AI 网关记账、幂等/锁/状态机/首题、诊断异步链路、限流、跨模块契约、Vue3 前端、Testcontainers 与 CI 硬断言，每章含「零基础慢讲 → 源码逐段讲解 → 注解/API 字典 → 常见坑 → 动手练」）；重写 `docs/reports/W2-工作文档.md`（按 W1 体例：阶段总览 → W2-01~W2-09 分步五段式 → 端到端验收证据 → 问题与修复记录 → 遗留与下一步 → 复现命令 → 文档索引）；README 版本与测试口径同步（472 单测 + 42 IT）
- 发布：补丁 tag `v0.3.1` 打在包含记账修复与 W2 文档的提交上，替代不含 `20764c5` 的 `v0.3.0` 作为发布候选；线上仍为 `v0.2.0`，待服务器开机后按 `release.sh v0.3.1` 发布

## [0.3.0] - 2027-01-01

### Added
- W2-08 测试复盘与 `v0.3.0`：`peilian-bootstrap` 引入 Testcontainers 1.21.4（先于 Spring Boot BOM 导入 `testcontainers-bom` 以兼容 Docker 29 的 API ≥1.40；单例 `mysql:8.0` + `redis:7-alpine`），`TestcontainersSupport` + `@DynamicPropertySource` 覆写 datasource/redis，8 个 IT 类共 42 例不再依赖手工 `PEILIAN_IT` 触发，默认纳入 `mvn verify` 与 GitHub Actions CI；surefire 配 `TESTCONTAINERS_RYUK_DISABLED=true` 避免 ryuk 镜像拉取超时，CI 加 42 例/`skipped=0` 硬断言防静默跳过；`DockerAvailableCondition` 双模式（Docker 可用→Testcontainers；无 Docker 且 `PEILIAN_IT=true`→本机 MySQL/Redis；否则自动跳过并说明原因）；根 pom 校准 `commons-compress` 1.27.1 修复 Spring Boot 3.5 BOM 覆盖 POI 5.4.1 依赖导致的 DOCX `NoSuchMethod`；全量 459 单测 + 42 IT 全绿；新增 `docs/reports/weekly-W2.md` 与 `docs/reports/W2-工作文档.md`，docs/05、docs/08、backlog、风险登记册同步；附注 tag `v0.3.0` 推送
- W2-07 前端工程初始化：Element Plus 按需自动导入（unplugin-auto-import + unplugin-vue-components，声明文件纳入版本控制）、`vite.config.ts` dev/preview 双代理、`styles/tokens.css` 手机优先规范（按钮 ≥44px、安全区、长文本断行）；`utils/request.ts` 统一请求封装（Bearer 注入、code 判定、401/20001 refresh 单飞并发共享并自动重放原请求、失败经回调跳登录、401/403/409/429 与配额 20029 分类提示）；`api/{types,auth,user,resume}.ts` 对齐后端 DTO（Long 转字符串）；`stores/auth.ts` token 持久化与用户信息/配额；路由守卫 + `StudentLayout` 底部导航 + `QuotaBar`；登录页、注册页、简历列表/上传页（格式与 5MB 校验、上传进度、2s 解析状态轮询、加载/空/错误三态、删除确认）。`npm run build`（vue-tsc + vite build）通过；本机浏览器实测注册→登录→简历页渲染（配额条、状态标签、底部导航）与 API 上传/列表链路通过
- W2-06 接口限流：`RateLimitScene` 枚举 + 方法级 `@RateLimit` 注解 + `RateLimitInterceptor`（读注解按「登录用户 + 场景」限流；未登录放行由安全链兜底，`peilian.rate-limit.enabled` 总开关）；`RateLimiter` Redis ZSET 滑动窗口（Lua 原子：窗口外清理 → 达上限拒绝并按窗口最早记录估算 Retry-After、拒绝不计数 → 未达上限写入 + PEXPIRE 惰性过期；键 `rl:{scene}:{uid}`；Redis 异常 fail-open 放行）；三场景挂注解——创建面试/发起诊断 20 次/60s（docs/05 验收口径）、上传简历 10 次/60s，阈值 `peilian.rate-limit.scenes.{code}.{limit,window-seconds}` 可覆盖（limit≤0 不限制）；限流命中 429/10029，data.reason=USER_RATE_LIMIT 带 scene/limit/retryAfterSeconds，GlobalExceptionHandler 据此补 `Retry-After` 响应头。测试：user 单测 63→82（限流器/拦截器/配置 19 个），bootstrap 新增 4 个真实 Redis IT（窗口内拒绝且不计数、滑出 2s 后恢复、用户隔离、并发 8 线程抢 3 额度恰好 3 成功）；全量单测 459 + 42 个 IT 连续两轮通过
- W2-05 简历诊断：`POST /api/v1/resumes/{resumeId}/diagnoses`（202 PENDING，Idempotency-Key 幂等：同 key 重放返回首次结果并附响应头、不同请求体 409/10009；校验简历 PARSED 归属 409/岗位归属 404/配额 20029）+ `GET /api/v1/diagnoses/{id}` 轮询（SUCCEEDED 含 score 与恰好 5 条改写建议）；异步链路 `DiagnosisQueue`（stream:resume-diag）+ `DiagnosisWorker`（消费 + XCLAIM pending 接管兜底）+ `DiagnosisProcessor`（Mock 输出不可解析时带修复指令重试 1 次，仍不合规置 FAILED 并退当日配额，refund 幂等）；MockProvider 新增 `MockDiagnosisGenerator`（技能词典 JD/简历交集差集评分 + 模板建议，任何输入出合规 JSON）；`IdempotencyService` 自 peilian-interview 迁至 peilian-common 供多模块复用（W2-04 引用同步更新）。测试：resume 单测 126→158（解析器/装配器/生成器/服务/控制器），bootstrap 新增 7 个真实 MySQL+Redis IT；修复 Worker 无 HTTP 上下文时 trace_id 为空串（无 MDC 时生成临时 traceId 并写 MDC）\n- W2-04 会话状态机与首题生成：`SessionStateMachine`（合法迁移表 + 条件更新乐观锁，0 行回查抛 409/40010 带当前状态）；`IdempotencyService`（Redis `idem:{uid}:{scene}:{key}` SETNX EX 600，同 key 重放返回首次结果、同 key 不同请求体 409/10009、并发等待 5s）与 `SessionCreateLock`（用户级 Redis 锁收敛跨 key 并发）；`FirstQuestionGenerator`（HybridRetriever 按难度检索 Top5 → PromptAssembler 装配 → AiGateway Q_GEN 生成，输出不可解析降级用检索 Top1 题干并记 `meta_json.degraded=true`，供应商不可用则整事务回滚）；`POST /api/v1/interviews` 创建会话并同步出首题（校验简历 PARSED 归属/岗位归属/配额 20029/进行中 409/40009 带 existingSessionId；事务内扣配额、回滚自动退还；`llm_call_logs` 记账带 session_id）。测试：interview 单测 73→131（状态机全矩阵/幂等/生成器/服务/控制器），bootstrap 新增 7 个真实 MySQL+Redis IT（含并发 5 次创建仅 1 成功）；修复 IT 交叉污染（测试上下文关闭后台解析调度，避免与 ResumeParse IT 抢消费；AI 记账补 trace_id）
- W2-03 混合检索：`MockEmbeddingService`（字符 2/3-gram 哈希 dim=128 确定性向量，L2 归一化）+ `VectorCodec`（float32 小端）落库 `question_vectors`；`InMemoryVectorIndex`（余弦 TopK + 分类元数据过滤）；`QuestionMapper.fullTextSearch`（MATCH AGAINST ngram 自然语言模式，支持分类/难度过滤）；`HybridRetriever` 两路各取 20 条 RRF(k=60) 融合、支持 excludeQuestionIds 与 Filters、任一路失败自动退化；题目创建/编辑/上下线/导入发布 `QuestionVectorEvent` 增量同步向量索引，启动 `@PostConstruct` 从 DB 加载（model/dim 不匹配自动重算）；管理端 `POST /admin/questions/reindex` 返回 `{indexed, failed, tookMs, model, dim}`。测试：interview 单测 47→73，新增 4 个真实 MySQL 集成测试；检索验收 20 条用例 Top3 命中 20/20（要求 ≥15）；全量 IT 24/24 通过
- W2-02 AI 网关记账与 Prompt 注册表：`ChatCommand` 扩展 `sessionId`/`promptVersion`（记账用）；`PromptRegistry` 读 `prompt_templates` ACTIVE 版本（Caffeine 缓存 TTL 可配，`refresh()` 主动失效），`render(scene, vars)` 做 `{{var}}` 替换与缺失变量校验（缺变量 70003、无 ACTIVE 模板 70001，读空表不抛）；`CostLedger` 记账骨架写 `llm_call_logs`（成功与失败都落库，成本取供应商报告值或按价格表估算，DB 失败仅 WARN 不影响主流程，`peilian.ai.ledger-enabled` 可关）；`DefaultAiGateway` 对成功/拒绝/供应商异常三类路径全部记账（旁路保护）。测试：ai 单测 12→40，新增 5 个真实 MySQL 集成测试（记账落库字段、失败落库、Prompt 缓存/渲染/缺失变量）
- W2-01 题库与目标岗位：V3 迁移 5 张表（questions、question_vectors、interview_sessions、interview_turns、interview_reports，含 `ft_questions_text` ngram 全文索引）；管理端题目接口 `GET/POST/PUT /api/v1/admin/questions`、`GET /{id}`、`PATCH /{id}/status` 上下线、`POST /import` JSONL 导入（`{imported,failed,errors[{line,message}]}`，逐行容错、空行占行号、≤2000 行、60001 整批拒绝）；分类/难度白名单、tags 去重归一化、`rubricPoints` → `rubric_json`；种子题库 102 题（`deploy/seed/questions-v1.jsonl`，11 类；EASY 25/NORMAL 68/HARD 9），`scripts/gen_seed_questions_sql.py` 生成 `V8__seed_questions.sql` 入库，`scripts/import-questions.sh` 可走管理接口导入；目标岗位 `POST/GET/GET{id}/DELETE /api/v1/job-targets`（标题 2–80、JD 30–5000、归属 404、软删）。测试：新增 47（interview）+ 20（resume）单测与 6 个真实 MySQL 集成测试；Flyway 开启 `out-of-order`（v0.2.0 库已应用 V4/V6，补跑 V3/V8）

### Changed
- docs：`docs/reports/W1-技术手册.md` 升级为**零基础详解版**（约 16550 行 / 1.2MB）：新增「第零部分 零基础预备篇」0.1~0.9 章（终端与文件、Java 语法上/下、Java 进阶、HTTP 与 REST、SQL 与 MySQL、Maven/IDEA/测试、Git/GitHub/CI、Linux/Docker/Nginx），每章含可运行最小示例、预期输出、报错翻译表、Q&A 与练习；29 章每章开头新增「零基础慢讲」（一句话说清 → 生活类比 → 不学它的后果 → 新词白话表 → 最小可运行示例 → 最容易卡住的 5 个 Q&A → 自检）；阅读方法与学习路线新增第零步与 D0 预备日
- docs：`docs/reports/W1-技术手册.md` 重写为**代码详解版**（29 章 + 六部分 + 附录 A~F，约 9600 行）：每章按「技术定义 → 脱离项目的最小示例 → 项目真实源码逐行/逐块讲解 → 注解与 API 字典 → 常见坑 → 动手练」组织，覆盖 W1 全部注解、配置、SQL、Lua、前端构建与部署脚本；新增第六部分 12 个综合练习、自测题（概念 30 / 读代码 12 / 动手 8 / 面试表达 10）、故障排查速查表与面试检查清单

### Planned
- W3：真实 AI 网关与降级预算、SSE 流式追问与断线续接、异步评估报告 → `v0.4.0`
- W4：评测集与校准、注入防护、语义缓存、监控看板 → `v0.5.0`

## [0.2.0] - 2027-01-01

### Added
- W1-01 后端基础设施：`peilian-bootstrap` 补齐持久层/Redis/Flyway/接口文档/监控依赖；拆分 `application-local.yml` 与 `application-prod.yml`（prod 缺环境变量启动即失败）
- W1-02 通用契约：统一响应与错误码、`GlobalExceptionHandler`、`TraceIdFilter`、`MaskUtils`/`HashUtils`/`JsonUtils`，31 个单测
- W1-03 数据层：Flyway 迁移 V1/V2/V4/V6（users、user_quota、job_targets、resumes、resume_diagnoses、prompt_templates、llm_call_logs、audit_logs 共 8 张表）；MyBatis-Plus 分页与时间自动填充；Jackson 长整型转字符串与时间格式约定
- W1-04 认证鉴权：Spring Security 无状态过滤链（20001/20003/20004 统一包络）；JWT HS256 Access Token；Refresh Token 不透明串 + Redis 白名单（`rt:{jti}`/`rt:used:{jti}`/`rt:user:{uid}`），一次性轮换与重放吊销全部会话；注册/登录/刷新/登出接口与 BCrypt 存储，35 个 user 模块单测
- W1-05 每日配额：`QuotaService`（`tryConsume`/`remaining`/`refund`）Redis Lua 预检（`quota:{uid}:{yyyyMMdd}:{type}`，TTL 至次日零点）+ MySQL 条件更新/`INSERT IGNORE` 抢占/异常回滚/上限校正，超限 429/20029 带 `{type,limit,resetAt}`；`GET /api/v1/users/me`（信息 + 当日配额快照）、`PATCH /api/v1/users/me`（改昵称）；28 个新增单测 + 真实 MySQL/Redis 并发集成测试（10 线程扣 3 额度仅 3 次成功）
- W1-06 简历上传：`POST/GET/DELETE /api/v1/resumes`；扩展名白名单（pdf/docx）+ 魔数校验（PDF `%PDF-`；DOCX 为 ZIP 且含 `[Content_Types].xml` 与 `word/document.xml`）+ 5MB 上限 + 文件名规范化（去路径/控制字符、超长截断）；`LocalFileStorage` 原子落盘与路径穿越防护；同用户 SHA-256 去重返回已有记录（200，`duplicated=true`），软删记录复活复用；单用户 10 份上限（409/30004）；分页列表、详情（`parsedJson` 对象化）、本人软删（越权 404）；63 个新增单测
- W1-07 简历解析：`DocumentTextExtractor`（PDFBox 3.0.4 / POI 5.4.1，损坏、加密、扫描件统一友好提示）；`MaskUtils` 脱敏后入库；`TaskQueue`/`RedisTaskQueue`（Redis Stream 消费组 + ZSet 延迟重试 + 死信流 `stream:resume-parse:dead`）；`ResumeParseWorker` 定时轮询、30s 消费组空闲认领（XCLAIM）、PENDING 超时补偿重投，重启不丢任务；`ResumeParseProcessor` 状态机 `PENDING→PARSING→PARSED/FAILED`（CAS 条件更新防并发覆盖），失败退避 `2s/8s/30s` 重试 3 次后进死信并置 `FAILED`；`AiGateway`/`MockProvider`/`MockResumeParser` 规则抽取档案 JSON（`schemaVersion:1`，name/education/skills/projects/awards/summary），`ResumeProfileValidator` 白名单校验与非法输出修复重试 1 次；上传新建/复活后自动入队；新增 42 个单测 + 7 个 `PEILIAN_IT=true` 集成测试
- W1-08 部署与 CI：`deploy/Dockerfile`（多阶段 Maven 3.9 + JDK 17 → JRE 17，非 root UID 10001）与 `deploy/Dockerfile.web`（Node 22 构建 → Nginx 1.27）；`deploy/docker-compose.prod.yml`（mysql/redis/backend/nginx 四容器，仅 nginx 80 与 backend `127.0.0.1:8080` 暴露，资源限额、健康检查、日志滚动、全部 `pull_policy: never`）；`deploy/nginx/peilian.container.conf`（history 路由兜底、`/api` 反代、SSE 专项、`/actuator` 与 Swagger 用 Basic Auth 保护）；`deploy/scripts/release.sh`（预检 → 首次离线导入基础镜像 → 构建/导出/scp → 远端 `docker load` + `compose up -d` + 60s 健康检查 + 失败自动回滚 + 旧镜像清理 + `RELEASES.md`/`.current_tag`）；`deploy/env.prod.example`；`.github/workflows/ci.yml`（push/PR 触发：后端 `mvn test` + 前端 `npm run build`，已全部通过）；在华为云 2C4G ECS 上线 v0.2.0，公网验证前端首页、健康检查/Swagger 的 401→Basic Auth 200、注册登录、DOCX 上传解析 `PARSED` 全通；服务器同步完成 SSH 公钥登录、强密码与禁用密码登录加固
- W1-09 文档与复盘：`docs/reports/weekly-W1.md` 周复盘；`docs/backlog.md` W1 条目置 `DONE`；`docs/10` 风险登记册补充国内镜像网络风险与缓解；`CHANGELOG` 归档 `v0.2.0`；打附注 tag `v0.2.0` 并推送（W1 出口：公网可用接口完成注册→登录→上传简历→查看解析档案，Mock 结构化输出字段正确）

## [0.1.0-alpha.0] - 2026-12-31

### Added
- 项目仓库骨架：Maven 8 模块 + Vue 3 前端 + eval + deploy 目录
- 设计文档：总览、需求、架构、数据模型、接口与 SSE 协议、开发计划、模块手册、工程规范、测试与评测、部署运维、风险登记
- 架构决策记录 ADR-0001 ~ ADR-0005
- Git 提交规范校验 hook 与开发脚本
- 本地依赖编排：docker-compose（MySQL 8 / Redis 7，可选 Prometheus + Grafana）
- 评测种子样例：评分一致性样本、Prompt 注入对抗样例
