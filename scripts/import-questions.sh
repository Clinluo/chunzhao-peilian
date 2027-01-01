#!/usr/bin/env bash
# 通过管理端接口导入 JSONL 题库（W2-01）。
# 用法：bash scripts/import-questions.sh [BASE_URL] ADMIN_EMAIL ADMIN_PASSWORD [JSONL_FILE]
# 注意：密码作为命令行参数会出现在 shell 历史中，仅用于本地/测试环境。
set -euo pipefail

BASE_URL="${1:-http://127.0.0.1:8080}"
ADMIN_EMAIL="${2:?用法: import-questions.sh BASE_URL ADMIN_EMAIL ADMIN_PASSWORD [JSONL_FILE]}"
ADMIN_PASSWORD="${3:?缺少管理员密码}"
FILE="${4:-deploy/seed/questions-v1.jsonl}"

if [ ! -f "$FILE" ]; then
  echo "文件不存在: $FILE" >&2
  exit 1
fi

LOGIN_BODY=$(printf '{"email":"%s","password":"%s"}' "$ADMIN_EMAIL" "$ADMIN_PASSWORD")
TOKEN=$(curl -sS -X POST "${BASE_URL}/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "$LOGIN_BODY" | python -c 'import json,sys; d=json.load(sys.stdin); print(d.get("data",{}).get("accessToken",""))')

if [ -z "$TOKEN" ]; then
  echo "登录失败，未取得 accessToken（请确认账号密码，以及该账号已设为 ADMIN）" >&2
  exit 1
fi

echo "开始导入: ${FILE}"
curl -sS -X POST "${BASE_URL}/api/v1/admin/questions/import" \
  -H "Authorization: Bearer ${TOKEN}" \
  -F "file=@${FILE}"
echo
