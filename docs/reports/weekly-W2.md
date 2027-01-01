# W2 周复盘（2027-01-01）

> 周期：W2（01-08 ~ 01-14）　里程碑：M2 可开面试 + 出首题 → `v0.3.0`

## 完成项

- W2-01 ~ W2-08 全部完成并当天闭环，远早于 01-14 节点；华为云服务器保持关机，开发与验收全部在本机完成。
- 能力闭环：题库 102 题与 JSONL 导入 → AI 网关记账与 Prompt 注册表 → 混合检索（Top3 命中 20/20）→ 会话状态机（乐观锁 40010）+ 幂等 + 并发创建锁 → 创建面试出首题 → 简历诊断（202 轮询 + Stream 异步）→ 限流 10029 + Retry-After → 前端登录/注册/简历页 → Testcontainers 集成测试纳入 `mvn verify` 与 CI。
- 质量：459 个单元测试 + 42 个集成测试（共 501 个 `@Test`）；`PEILIAN_IT=true mvn -o verify` 全绿，前端 `npm run build` 干净通过；本机浏览器实测手机视口注册→登录→简历上传/列表/配额条。

## 偏差与问题

- 无进度偏差；计划外收获是补齐 `commons-compress` 版本校准（Spring Boot BOM 1.24.0 覆盖 POI 5.4.1 所需 1.27.1，导致 DOCX 读写 `NoSuchMethod`）。
- 坑 1：后台 `@Scheduled` Worker 在共享 Spring 上下文里与 IT 抢消费 Redis Stream。→ 新增 test shadow `application-local.yml` 关闭调度，异步链路由测试手动 `tick()` 驱动。
- 坑 2：Worker 线程无 HTTP MDC，`llm_call_logs.trace_id` 为空触发 NOT NULL 失败。→ 无 MDC 时生成临时 traceId 并写入，finally 清理。
- 坑 3：Docker 29 拒绝旧 API 1.32，而 Spring Boot 3.5 BOM 钉住 Testcontainers 1.21.0，导致 CI 上 42 个 IT 静默跳过；ryuk 镜像又因国内网络拉不下来；且 CI 无 `.env` 时 `${JWT_SECRET}` 未解析仅 13 字节，触发 `JwtService` 32 字节校验失败。→ 先于 BOM 导入 `testcontainers-bom:1.21.4`、surefire 配 `TESTCONTAINERS_RYUK_DISABLED=true`、test shadow yml 给测试专用 JWT 密钥，CI 加 42 例/`skipped=0` 硬断言；`PEILIAN_IT=true` 保留为无 Docker 时的本机回退。
- 坑 4：Vite dev 依赖预构建清理临时目录触发本机批量删除保护。→ 改用 `vite preview` 托管 `dist` 完成浏览器冒烟。

## 下周调整（W3 → `v0.4.0`）

- 按 W3-01 ~ W3-08 推进：真实 OpenAI 兼容 Provider、主备降级与预算闸门、SSE 流式追问 + Redis Stream 断线续接、会话超时与异步评估报告。
- 发布 `v0.3.0` 到华为云前需通知用户开机，按 `deploy/scripts/release.sh v0.3.0` 发布并公网验收主链路。
- 风险关注：R01（进度健康）、R05/R06（真实模型接入后的供应商稳定性与成本）、R15（流式实现，W3 核心风险）。
