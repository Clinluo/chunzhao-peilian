# 春招陪练（chunzhao-peilian）

[![CI](https://github.com/Clinluo/chunzhao-peilian/actions/workflows/ci.yml/badge.svg)](https://github.com/Clinluo/chunzhao-peilian/actions/workflows/ci.yml)

面向 Java 后端校招的 AI 模拟面试与求职备战平台：上传简历 → 粘贴 JD → 模拟面试（流式追问）→ 可解释的评估报告 → 面经社区与学习计划。

> 当前版本：`v0.3.1`（2027-01-02）—— 在 `v0.3.0` 基础上修复简历解析链路的 AI 记账缺失（`traceId` 兜底），并补上 W2 技术手册与工作文档；W1+W2 能力：认证鉴权、配额与接口限流、简历上传/解析/JD 诊断、102 题题库与混合检索、面试会话状态机与首题生成、前端登录/注册/简历页，42 个集成测试由 Testcontainers 纳入 `mvn verify` 与 CI；线上仍运行 `v0.2.0`（http://114.116.207.127/），待服务器开机后发布 `v0.3.1`
> 开发起点：2027-01-01，目标 `v1.0.0`：2027-02-11（春招正式批前）

## 为什么做这个项目

- **真实价值**：自己和同学就是第一批用户，春招前可内测 30+ 人、100+ 场面试，拿到真实使用数据。
- **综合度高**：学生端 H5 + 管理后台 + 题库/检索 + 面试状态机 + 流式输出 + 面经社区 + 审核 + 配额计费 + 监控。
- **技术护城河**：把"不可靠的 LLM"工程化为"可评分、可追溯、可降级、算得清成本"的面试服务，而不是一个套壳聊天框。

## 仓库结构

```
chunzhao-peilian/
├── docs/                      # 设计、计划、规范（先读 docs/00-项目总览.md）
│   └── adr/                   # 架构决策记录
├── backend/                   # Maven 多模块（模块化单体）
│   ├── peilian-common         # 通用契约：响应、错误码、异常、工具
│   ├── peilian-ai             # AI 网关：多模型路由、降级、缓存、Prompt 版本、成本记账
│   ├── peilian-user           # 用户、认证鉴权、配额
│   ├── peilian-resume         # 简历上传/解析/脱敏/诊断、目标岗位
│   ├── peilian-interview      # 题库检索、面试会话状态机、流式追问、评估报告
│   ├── peilian-community      # 面经社区、评论、点赞、举报与审核
│   ├── peilian-admin          # 管理后台接口、审计日志
│   └── peilian-bootstrap      # 启动模块：配置、Flyway 迁移、可观测性
├── frontend/                  # Vue 3 + Vite + TypeScript（学生端 + 管理端同一应用双布局）
├── eval/                      # AI 评测：数据集 schema、种子样例、一致性脚本
├── deploy/                    # docker-compose、Nginx、Prometheus
├── scripts/                   # 开发脚本（hooks 安装等）
└── .githooks/                 # Git hooks（提交信息校验）
```

## 文档导航

| 文档 | 内容 |
|---|---|
| [docs/00-项目总览.md](docs/00-项目总览.md) | 定位、价值主张、成功指标、关键假设 |
| [docs/01-需求规格说明.md](docs/01-需求规格说明.md) | 角色、业务规则、用户故事与验收标准、非功能需求 |
| [docs/02-系统架构设计.md](docs/02-系统架构设计.md) | 模块边界、关键时序、技术选型、横切设计 |
| [docs/03-数据模型设计.md](docs/03-数据模型设计.md) | ER 图、表结构、状态机、索引、脱敏 |
| [docs/04-接口与流式协议.md](docs/04-接口与流式协议.md) | REST 约定、错误码、SSE 协议、端点清单 |
| [docs/05-开发计划与排期.md](docs/05-开发计划与排期.md) | 6 周里程碑、WBS、每周任务与出口标准 |
| [docs/06-模块开发手册.md](docs/06-模块开发手册.md) | 每个模块的实现步骤、类清单、测试点、DoD |
| [docs/07-工程规范与版本管理.md](docs/07-工程规范与版本管理.md) | 分支模型、提交规范、版本号、发布流程、代码规范 |
| [docs/08-测试与AI评测方案.md](docs/08-测试与AI评测方案.md) | 测试分层、评测集构建、指标公式、通过阈值 |
| [docs/09-部署与运维手册.md](docs/09-部署与运维手册.md) | 环境、Compose、Nginx、监控告警、回滚、Runbook |
| [docs/10-风险登记册.md](docs/10-风险登记册.md) | 风险、概率影响、应对与触发条件 |
| [docs/backlog.md](docs/backlog.md) | Epic / Story 清单与状态（开发时逐项勾选） |
| [docs/adr/](docs/adr/README.md) | 架构决策记录（ADR-0001 ~ 0005） |
| [docs/reports/W1-工作文档.md](docs/reports/W1-工作文档.md) / [W2-工作文档.md](docs/reports/W2-工作文档.md) | 各阶段逐项实施记录、验收数据与踩坑清单 |
| [docs/reports/weekly-W1.md](docs/reports/weekly-W1.md) / [weekly-W2.md](docs/reports/weekly-W2.md) | 周复盘（完成项、偏差与下周调整） |

## 环境要求

| 工具 | 版本 | 说明 |
|---|---|---|
| JDK | 17（必需） | 本机默认 `java` 是 25，构建前需设置 `JAVA_HOME=D:\app\jdk17` |
| Maven | 3.9+ | 本机 3.9.11 |
| Node.js | 20+ | 本机 22 |
| Docker | 24+ | 跑 MySQL / Redis |

## 快速开始（本地开发）

```bash
# 1. 安装提交信息校验 hook（只需一次）
bash scripts/setup-dev.sh

# 2. 启动本地依赖（MySQL 8 + Redis 7）
cp .env.example .env
docker compose --env-file .env -f deploy/docker-compose.yml up -d mysql redis

# 3. 编译后端（注意 JDK 17）
JAVA_HOME=D:/app/jdk17 mvn -f backend/pom.xml -DskipTests package

# 4. 启动后端（local profile 自动读取根目录 .env；本机 8080 被占用，本地端口为 8081）
JAVA_HOME=D:/app/jdk17 java -jar backend/peilian-bootstrap/target/peilian-bootstrap-0.1.0-alpha.0.jar
# 验证：
#   curl http://127.0.0.1:8081/actuator/health   → status UP，components 含 db / redis
#   http://127.0.0.1:8081/swagger-ui.html        → 接口文档（local 开启，prod 默认关闭）

# 5. 前端（登录/注册/简历上传与列表页已可用）
cd frontend && npm install && npm run dev
```

## 测试与部署

```bash
cd backend && JAVA_HOME=D:/app/jdk17 mvn verify
# 472 个单测 + 42 个集成测试（共 514）；Testcontainers 自动启动一次性 MySQL 8 / Redis 7（无需预先启动 compose）
# 无 Docker 时才回退直连本地中间件：PEILIAN_IT=true JAVA_HOME=D:/app/jdk17 mvn verify
# 仅单跑某个 IT：mvn -pl peilian-bootstrap -am test -Dtest=ResumeParseIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false
cd ../frontend && npm run build             # vue-tsc 类型检查 + vite build

# 生产部署（本机构建镜像并上传服务器，详见 docs/09 第 3 节）
DEPLOY_HOST=<服务器公网IP> bash deploy/scripts/release.sh v0.3.1
```

CI 由 GitHub Actions 执行后端 `mvn -B -ntp test`（Linux runner 下含 Testcontainers 集成测试）与前端构建（`.github/workflows/ci.yml`）。

## 版本与分支

- 主干 `main` 始终可构建、可部署；功能在 `feat/<scope>-<desc>` 短分支开发，通过 PR 自查后 squash 合并。
- 提交信息遵循 Conventional Commits，scope 取值见 [docs/07](docs/07-工程规范与版本管理.md)。
- 版本号遵循 SemVer，里程碑打 tag：`v0.1.0-alpha.0`（脚手架）→ `v0.2.0`（W1 认证与简历解析）→ `v0.3.0`（W2 题库检索与出首题）→ `v0.3.1`（W2 回归修复补丁：记账 traceId 兜底）→ `v1.0.0`（内测完成）。

## 变更记录

见 [CHANGELOG.md](CHANGELOG.md)。
