#!/bin/sh
# 一次性开发环境初始化：启用 Git hooks、检查本机工具版本
set -e

echo "==> 启用提交信息校验 hook (core.hooksPath=.githooks)"
git config core.hooksPath .githooks
chmod +x .githooks/commit-msg 2>/dev/null || true

echo "==> 检查工具链"
printf "git : "; git --version || true
printf "java: "; java -version 2>&1 | head -n 1 || true
printf "mvn : "; mvn -v 2>&1 | head -n 1 || true
printf "node: "; node -v || true
printf "npm : "; npm -v || true
printf "docker: "; docker --version || true

echo "==> 提示"
echo "1) 本项目要求 JDK 17。若默认 java 为 25，请设置: export JAVA_HOME=/d/app/jdk17  (Git Bash) 或在系统环境变量中切换"
echo "2) 复制环境变量样例: cp .env.example .env"
echo "3) 启动依赖: docker compose --env-file .env -f deploy/docker-compose.yml up -d mysql redis"
echo "4) 构建后端: JAVA_HOME=/d/app/jdk17 mvn -f backend/pom.xml -DskipTests package"
echo "完成。"
