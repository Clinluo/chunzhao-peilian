#!/usr/bin/env bash
# W1-08 发布脚本：本机构建镜像 → docker save/scp 上传 → 服务器 docker load + compose up -d + 健康检查/自动回滚
#
# 用法（项目根目录或任意目录执行）：
#   DEPLOY_HOST=<服务器公网IP> bash deploy/scripts/release.sh [TAG]
#   TAG 默认取当前提交短 SHA；发版时传语义化版本，如 bash deploy/scripts/release.sh v0.2.0
#
# 前置条件：
#   1) 本机已安装 Docker、Git Bash（或 Linux/macOS shell）；本机 SSH 公钥已加入服务器 root 的 authorized_keys
#   2) 服务器 /opt/peilian/.env 已按 deploy/env.prod.example 配置（chmod 600），并已安装 docker/compose/curl/openssl
#   3) 可用环境变量覆盖：DEPLOY_HOST（必填）、DEPLOY_USER（root）、DEPLOY_PORT（22）、
#      DEPLOY_PATH（/opt/peilian）、DEPLOY_SSH_KEY（~/.ssh/id_rsa）、SKIP_BUILD=1 复用本机已有镜像
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT_DIR"

DEPLOY_HOST="${DEPLOY_HOST:-}"
DEPLOY_USER="${DEPLOY_USER:-root}"
DEPLOY_PORT="${DEPLOY_PORT:-22}"
DEPLOY_PATH="${DEPLOY_PATH:-/opt/peilian}"
SSH_KEY="${DEPLOY_SSH_KEY:-$HOME/.ssh/id_rsa}"

TAG="${1:-$(git rev-parse --short HEAD)}"
GIT_SHA="$(git rev-parse --short HEAD)"

SSH_OPTS=(-o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=15 -o ServerAliveInterval=15 -i "$SSH_KEY" -p "$DEPLOY_PORT")
SCP_OPTS=(-o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=15 -i "$SSH_KEY" -P "$DEPLOY_PORT")

ssh_remote() {
  ssh "${SSH_OPTS[@]}" "${DEPLOY_USER}@${DEPLOY_HOST}" "$@"
}

scp_to() {
  scp "${SCP_OPTS[@]}" "$1" "${DEPLOY_USER}@${DEPLOY_HOST}:$2"
}

say() { printf '\n==> %s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

[ -n "$DEPLOY_HOST" ] || die "请设置 DEPLOY_HOST=<服务器公网 IP>，例如：DEPLOY_HOST=1.2.3.4 bash deploy/scripts/release.sh v0.2.0"

# ---------- 0. 本地与远端预检（先失败，避免白等构建） ----------
say "发布目标: ${DEPLOY_USER}@${DEPLOY_HOST}:${DEPLOY_PATH}  TAG=${TAG} (${GIT_SHA})"

[ -f "$SSH_KEY" ] || die "找不到 SSH 私钥: $SSH_KEY（可设置 DEPLOY_SSH_KEY）"
docker info >/dev/null 2>&1 || die "本机 Docker 未运行"
[ -f deploy/Dockerfile ] && [ -f deploy/Dockerfile.web ] || die "缺少 Dockerfile"
[ -f deploy/docker-compose.prod.yml ] || die "缺少 deploy/docker-compose.prod.yml"

if ! ssh_remote "true"; then
  die "无法免密 SSH 到 ${DEPLOY_USER}@${DEPLOY_HOST}（把本机公钥加入服务器 authorized_keys 后重试）"
fi

ssh_remote "set -e
  command -v docker >/dev/null || { echo 'remote: docker 未安装'; exit 3; }
  docker compose version >/dev/null 2>&1 || { echo 'remote: docker compose v2 不可用'; exit 3; }
  command -v curl >/dev/null || { echo 'remote: curl 未安装'; exit 3; }
  command -v openssl >/dev/null || { echo 'remote: openssl 未安装'; exit 3; }
  [ -f '${DEPLOY_PATH}/.env' ] || { echo 'remote: 缺少 ${DEPLOY_PATH}/.env，请按 deploy/env.prod.example 创建并 chmod 600'; exit 3; }
  for k in MYSQL_ROOT_PASSWORD MYSQL_DATABASE MYSQL_USER MYSQL_PASSWORD REDIS_PASSWORD JWT_SECRET OPS_BASIC_AUTH_USER OPS_BASIC_AUTH_PASSWORD; do
    grep -q \"^\${k}=.\" '${DEPLOY_PATH}/.env' || { echo \"remote: .env 缺少变量 \${k}\"; exit 3; }
  done
  mkdir -p '${DEPLOY_PATH}/images' '${DEPLOY_PATH}/nginx' '${DEPLOY_PATH}/data/resumes' '${DEPLOY_PATH}/logs'
" || die "服务器预检失败（见上方 remote 提示）"

# ---------- 0.5 服务器缺少基础镜像时从本机离线导入（仅首次部署/升级基础镜像时发生） ----------
MISSING_BASE="$(ssh_remote 'for i in mysql:8.0 redis:7-alpine; do docker image inspect "$i" >/dev/null 2>&1 || echo "$i"; done' | tr '\n' ' ' | sed 's/ $//')"
if [ -n "$MISSING_BASE" ]; then
  say "服务器缺少基础镜像（${MISSING_BASE}），从本机导出上传（仅首次，约 1~2 分钟）"
  for img in $MISSING_BASE; do
    docker image inspect "$img" >/dev/null 2>&1 || die "本机缺少基础镜像 ${img}，请先 docker pull ${img} 或启动本地 compose 依赖后再发布"
  done
  BASE_TAR="/tmp/peilian-base-images.tar.gz"
  # shellcheck disable=SC2086
  docker save $MISSING_BASE | gzip -1 > "$BASE_TAR"
  ls -lh "$BASE_TAR" | awk '{print "基础镜像包大小: " $5}'
  scp_to "$BASE_TAR" "${DEPLOY_PATH}/images/peilian-base-images.tar.gz.part"
  ssh_remote "mv '${DEPLOY_PATH}/images/peilian-base-images.tar.gz.part' '${DEPLOY_PATH}/images/peilian-base-images.tar.gz' && docker load -i '${DEPLOY_PATH}/images/peilian-base-images.tar.gz' | sed 's/^/[remote] /' && rm -f '${DEPLOY_PATH}/images/peilian-base-images.tar.gz'"
  rm -f "$BASE_TAR"
else
  say "服务器基础镜像已就绪（mysql:8.0 / redis:7-alpine）"
fi

# ---------- 1. 构建镜像（BuildKit 缓存 Maven/npm 依赖） ----------
if [ "${SKIP_BUILD:-0}" != "1" ]; then
  say "构建后端镜像 peilian-backend:${TAG}（多阶段 Maven 构建，首次较慢）"
  DOCKER_BUILDKIT=1 docker build -f deploy/Dockerfile -t "peilian-backend:${TAG}" .

  say "构建前端镜像 peilian-web:${TAG}（多阶段 Node 构建）"
  DOCKER_BUILDKIT=1 docker build -f deploy/Dockerfile.web -t "peilian-web:${TAG}" .
else
  say "SKIP_BUILD=1，复用本机镜像 peilian-backend:${TAG} / peilian-web:${TAG}"
  docker image inspect "peilian-backend:${TAG}" >/dev/null 2>&1 || die "本机不存在 peilian-backend:${TAG}"
  docker image inspect "peilian-web:${TAG}" >/dev/null 2>&1 || die "本机不存在 peilian-web:${TAG}"
fi

# ---------- 2. 导出并上传镜像 ----------
# 固定使用 POSIX 风格 /tmp（Git Bash 下会映射到系统临时目录），避免与 Windows 原生路径混用
TAR_LOCAL="/tmp/peilian-images-${TAG}.tar.gz"
trap 'rm -f "$TAR_LOCAL"' EXIT
say "导出镜像 docker save | gzip → ${TAR_LOCAL}"
docker save "peilian-backend:${TAG}" "peilian-web:${TAG}" | gzip -1 > "$TAR_LOCAL"
ls -lh "$TAR_LOCAL" | awk '{print "镜像包大小: " $5}'

say "上传镜像包与 docker-compose.prod.yml"
scp_to "$TAR_LOCAL" "${DEPLOY_PATH}/images/peilian-images-${TAG}.tar.gz.part"
ssh_remote "mv '${DEPLOY_PATH}/images/peilian-images-${TAG}.tar.gz.part' '${DEPLOY_PATH}/images/peilian-images-${TAG}.tar.gz'"
scp_to "deploy/docker-compose.prod.yml" "${DEPLOY_PATH}/docker-compose.prod.yml.tmp"
ssh_remote "mv '${DEPLOY_PATH}/docker-compose.prod.yml.tmp' '${DEPLOY_PATH}/docker-compose.prod.yml'"

# ---------- 3. 服务器加载、启动、健康检查、失败自动回滚 ----------
say "服务器加载镜像并发布（含 60s 健康检查与自动回滚）"
ssh_remote "DEPLOY_PATH='${DEPLOY_PATH}' bash -s -- '${TAG}' '${GIT_SHA}'" <<'REMOTE'
set -euo pipefail
DEPLOY_PATH="${DEPLOY_PATH:-/opt/peilian}"
TAG="$1"
GIT_SHA="${2:-}"
cd "$DEPLOY_PATH"
ENV_FILE="$DEPLOY_PATH/.env"
COMPOSE_FILE="$DEPLOY_PATH/docker-compose.prod.yml"

compose() {
  APP_TAG="$1" docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" "${@:2}"
}

# 将当前运行版本写入 .env 的 APP_TAG，便于服务器上直接执行 compose ps/logs 等运维命令
set_env_tag() {
  if grep -q '^APP_TAG=' "$ENV_FILE"; then
    sed -i "s/^APP_TAG=.*/APP_TAG=$1/" "$ENV_FILE"
  else
    printf '\nAPP_TAG=%s\n' "$1" >> "$ENV_FILE"
  fi
  chmod 600 "$ENV_FILE"
}

# 3.1 首次发布生成运维接口 Basic Auth 文件（apr1 哈希，后续不再覆盖，改密码需手动删掉该文件）
if [ ! -s nginx/htpasswd ]; then
  OPS_USER="$(grep -E '^OPS_BASIC_AUTH_USER=' "$ENV_FILE" | tail -1 | cut -d= -f2-)"
  OPS_PASS="$(grep -E '^OPS_BASIC_AUTH_PASSWORD=' "$ENV_FILE" | tail -1 | cut -d= -f2-)"
  [ -n "$OPS_USER" ] && [ -n "$OPS_PASS" ] || { echo "[remote] .env 缺少 OPS_BASIC_AUTH_USER/PASSWORD"; exit 1; }
  printf '%s:%s\n' "$OPS_USER" "$(openssl passwd -apr1 "$OPS_PASS")" > nginx/htpasswd
  chmod 644 nginx/htpasswd
  echo "[remote] 已生成 nginx/htpasswd（用户: ${OPS_USER}）"
fi

# 3.2 加载镜像
docker load -i "images/peilian-images-${TAG}.tar.gz" | sed 's/^/[remote] /'

# 3.3 记录上一个版本，准备回滚
PREV_TAG="$(cat .current_tag 2>/dev/null || true)"
echo "[remote] 当前版本: ${PREV_TAG:-（首次部署）} → 新版本: ${TAG}"

# 3.4 挂载目录归属容器内非 root 用户（UID 10001）
mkdir -p data/resumes logs
chown -R 10001:10001 data/resumes logs

# 3.5 启动/重建应用与 Nginx（restart nginx 确保刷新 backend 的容器 DNS）
set_env_tag "$TAG"
if ! compose "$TAG" up -d --remove-orphans; then
  echo "[remote] compose up 失败"
  if [ -n "$PREV_TAG" ] && docker image inspect "peilian-backend:${PREV_TAG}" >/dev/null 2>&1; then
    echo "[remote] 回滚到 ${PREV_TAG}"
    set_env_tag "$PREV_TAG"
    compose "$PREV_TAG" up -d --remove-orphans || true
  fi
  exit 1
fi
compose "$TAG" restart nginx >/dev/null 2>&1 || true

# 3.6 健康检查（本机回环 127.0.0.1:8080/actuator/health，最多 60s）
HEALTH_OK=0
for i in $(seq 1 60); do
  if curl -fsS --max-time 3 http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
    HEALTH_OK=1
    break
  fi
  sleep 1
done

if [ "$HEALTH_OK" != "1" ]; then
  echo "[remote] 健康检查失败，最近日志："
  compose "$TAG" logs --tail=40 backend || true
  if [ -n "$PREV_TAG" ] && docker image inspect "peilian-backend:${PREV_TAG}" >/dev/null 2>&1; then
    echo "[remote] 自动回滚到 ${PREV_TAG}"
    set_env_tag "$PREV_TAG"
    compose "$PREV_TAG" up -d --remove-orphans || true
    compose "$PREV_TAG" restart nginx >/dev/null 2>&1 || true
  fi
  exit 1
fi

# 3.7 Nginx 入口检查（80 端口首页 200；最多 10s）
NGINX_OK=0
for i in $(seq 1 10); do
  if curl -fsS --max-time 3 -o /dev/null http://127.0.0.1/ 2>/dev/null; then NGINX_OK=1; break; fi
  sleep 1
done
if [ "$NGINX_OK" != "1" ]; then
  echo "[remote] Nginx 入口检查失败，最近日志："
  compose "$TAG" logs --tail=30 nginx || true
  exit 1
fi

# 3.8 记录发布结果
printf '%s\n' "$TAG" > .current_tag
{
  echo "## $(date '+%Y-%m-%d %H:%M:%S %z')  ${TAG}  (${GIT_SHA:-?})"
  echo "- 上一版本: ${PREV_TAG:-无}"
} >> RELEASES.md
rm -f "images/peilian-images-${TAG}.tar.gz"

# 3.9 清理旧镜像（保留当前版本与上一版本用于回滚）
for img in $(docker images --format '{{.Repository}}:{{.Tag}}' | grep -E '^peilian-(backend|web):' || true); do
  case "$img" in
    "peilian-backend:${TAG}"|"peilian-web:${TAG}"|"peilian-backend:${PREV_TAG:-__none__}"|"peilian-web:${PREV_TAG:-__none__}") ;;
    *) docker rmi "$img" >/dev/null 2>&1 || true ;;
  esac
done
docker image prune -f >/dev/null 2>&1 || true

echo "[remote] 发布成功: ${TAG}（上一版本: ${PREV_TAG:-无}）"
REMOTE

say "发布完成"
cat <<EOF
访问地址:
  前端首页        http://${DEPLOY_HOST}/
  健康检查        http://${DEPLOY_HOST}/actuator/health   （Basic Auth，账号见服务器 .env 的 OPS_BASIC_AUTH_USER）
  Swagger         http://${DEPLOY_HOST}/swagger-ui.html   （Basic Auth；需服务器 .env 设置 SPRINGDOC_ENABLED=true）
回滚方式:
  在服务器执行: cd ${DEPLOY_PATH} && APP_TAG=<上一个版本> docker compose --env-file .env -f docker-compose.prod.yml up -d && docker compose --env-file .env -f docker-compose.prod.yml restart nginx
EOF
