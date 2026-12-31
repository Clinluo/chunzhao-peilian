# deploy

| 文件 | 用途 |
|---|---|
| `docker-compose.yml` | 本地/测试依赖：MySQL 8、Redis 7；`--profile observability` 加 Prometheus + Grafana。所有服务 `restart: "no"`，不随 Docker 自动启动，需手动 `up -d` |
| `docker-compose.prod.yml` | 生产单机编排（project `peilian-prod`）：`mysql` + `redis` + `backend` + `nginx`；仅 `nginx:80` 对外、`backend` 绑定 `127.0.0.1:8080` 供本机健康检查；目录挂载 `./data/resumes`、`./logs` |
| `Dockerfile` | 后端运行镜像（多阶段 Maven 3.9 + JDK 17 构建 → JRE 17 运行，非 root UID 10001） |
| `Dockerfile.web` | 前端 + Nginx 镜像（多阶段 Node 22 构建 → `nginx:1.27-alpine`），内置 `deploy/nginx/peilian.container.conf` |
| `env.prod.example` | 服务器 `/opt/peilian/.env` 模板（MySQL/Redis/JWT/运维 Basic Auth/业务开关） |
| `nginx/peilian.container.conf` | 容器版 Nginx：前端 history 路由兜底、`/api` 反代、SSE 专项、`/actuator`+Swagger 的 Basic Auth 保护 |
| `nginx/peilian.conf` | 域名 + HTTPS（Let's Encrypt）阶段模板（后续启用） |
| `prometheus/prometheus.yml` | 抓取应用 `/actuator/prometheus` |
| `scripts/release.sh` | 发布脚本：本机构建镜像 → `docker save/scp` → 服务器 `docker load` + compose 启动 + 60s 健康检查 + 失败自动回滚 |

## 本地开发依赖

```bash
cp .env.example .env
docker compose --env-file .env -f deploy/docker-compose.yml up -d mysql redis
```

## 生产发布（W1-08）

服务器（华为云 ECS 2C4G）初始化与部署步骤见 `docs/09-部署与运维手册.md` 第 3 节。简要流程：

```bash
# 一次性准备（服务器，root）：
#   /opt/peilian/.env（按 deploy/env.prod.example 填生产随机密钥，chmod 600）
# 本机（项目根目录）：
bash deploy/scripts/release.sh v0.2.0
```

脚本会构建 `peilian-backend:<tag>` / `peilian-web:<tag>` 两个镜像并发布，健康检查失败自动回滚到上一版本；发布记录追加到服务器 `/opt/peilian/RELEASES.md`。
