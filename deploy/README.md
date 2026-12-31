# deploy

| 文件 | 用途 |
|---|---|
| `docker-compose.yml` | 本地/测试依赖：MySQL 8、Redis 7；`--profile observability` 加 Prometheus + Grafana。所有服务 `restart: "no"`，不随 Docker 自动启动，需手动 `up -d` |
| `nginx/peilian.conf` | 生产 Nginx 模板（静态托管 + `/api` 反代 + SSE 专项配置） |
| `prometheus/prometheus.yml` | 抓取应用 `/actuator/prometheus` |
| `scripts/` | `release.sh`（W1）、`backup.sh` / `restore.sh`（W5）、生产 `docker-compose.prod.yml`（W1）——按 docs/09 落地 |

快速启动依赖：

```bash
cp .env.example .env
docker compose --env-file .env -f deploy/docker-compose.yml up -d mysql redis
```
