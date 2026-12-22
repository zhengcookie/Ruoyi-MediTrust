#!/usr/bin/env bash
# login-smoke.sh — 端到端登录冒烟：图形验证码 → 登录 → 取用户信息 → 业务接口
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
export no_proxy="127.0.0.1,localhost"; export NO_PROXY="${no_proxy}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY

PORT="$(cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "")"
[[ -n "${PORT}" ]] || { echo "无 backend.port，先启动后端"; exit 1; }
BASE="http://127.0.0.1:${PORT}"
RCLI="${PREFIX}/runtime/redis/redis-cli"
REPORT="${PREFIX}/runtime/redis/redis-server"

echo "=== 0. jar 内 static 是否就位 ==="
echo "  static 条目数: $(jar tf "${PREFIX}/app/ruoyi-admin.jar" 2>/dev/null | grep -c 'BOOT-INF/classes/static/')"

echo "=== 1. 图形验证码 ==="
CAP="$(curl -s -m 8 "${BASE}/captchaImage")"
UUID="$(echo "${CAP}" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')"
echo "  uuid=${UUID}"
[[ -n "${UUID}" ]] || { echo "  取不到 uuid，响应=${CAP:0:200}"; exit 1; }

echo "=== 2. 从 Redis 取验证码答案 ==="
CODE="$("${RCLI}" -p 16379 -n 0 get "captcha_codes:${UUID}" 2>/dev/null | tr -d '"')"
echo "  code=${CODE}"
[[ -n "${CODE}" ]] || { echo "  Redis 里没有该 key，登录无法自动验证"; }

echo "=== 3. 登录 admin ==="
RESP="$(curl -s -m 10 -X POST "${BASE}/login" -H 'Content-Type: application/json' \
    -d "{\"username\":\"admin\",\"password\":\"admin123\",\"code\":\"${CODE}\",\"uuid\":\"${UUID}\"}")"
echo "  ${RESP:0:220}"
TOKEN="$(echo "${RESP}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')"
[[ -n "${TOKEN}" ]] || { echo "  登录失败"; exit 1; }

echo "=== 4. getInfo ==="
curl -s -m 10 "${BASE}/getInfo" -H "Authorization: Bearer ${TOKEN}" | head -c 300; echo

echo "=== 5. 业务接口（用户列表） ==="
curl -s -m 10 "${BASE}/system/user/list?pageNum=1&pageSize=3" -H "Authorization: Bearer ${TOKEN}" | head -c 300; echo

echo "=== 6. 链上状态（后端视角） ==="
curl -s -m 10 "${BASE}/blockchain/status" -H "Authorization: Bearer ${TOKEN}" | head -c 300; echo
