# deploy/scripts（计划清单）

| 脚本 | 计划周 | 职责（详见 docs/09 第 6、8 节） |
|---|---|---|
| `release.sh <tag>` | W1 | 构建镜像 → 上传/加载 → `docker compose -f docker-compose.prod.yml up -d` → 健康检查 60s → 失败自动回滚上一 tag |
| `backup.sh` | W5 | MySQL `mysqldump --single-transaction` 压缩备份，保留 14 天，权限 600；简历文件目录打包 |
| `restore.sh <file>` | W5 | 恢复备份并跑冒烟（仅演练/灾难恢复） |
| `docker-compose.prod.yml` | W1 | 生产编排：app + mysql + redis，端口只绑 127.0.0.1，卷与日志配置 |
| `Dockerfile` | W1 | 多阶段构建（maven:3.9-temurin-17 → temurin:17-jre），非 root 运行 |
