#!/usr/bin/env bash
# login-all-demos.sh — 重启后端后用三个演示账号各登一次，确认链路（含链上身份绑定）打通。
set -uo pipefail
P=/opt/meditrust
systemctl restart meditrust-backend
for i in $(seq 1 60); do
  [[ -s "$P/data/run/backend.port" ]] && curl -s -o /dev/null --max-time 2 "http://127.0.0.1:$(cat $P/data/run/backend.port)/captchaImage" && break
  sleep 1
done
PORT=$(cat "$P/data/run/backend.port")
BASE="http://127.0.0.1:${PORT}"
echo "后端端口 ${PORT}"

login_one() { # $1=userName $2=userType $3=label
  local u="$1" t="$2" label="$3" uuid code resp
  uuid=$(curl -s "${BASE}/captchaImage" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')
  code=$(code_from_redis "$uuid")
  resp=$(curl -s -X POST "${BASE}/login" \
    -d "userName=${u}&password=admin123&userType=${t}&code=${code}&uuid=${uuid}")
  echo "--- ${label} (${u}/userType=${t}) ---"
  printf '%s\n' "${resp}" | head -c 600; echo
}

# RuoYi 把图形验证码明文存在 Redis 的 captcha_codes:{uuid}，GET 出来是纯字符串（带双引号）。
# 演示环境直接从本地 Redis 读，避免为了自动化去改后端的验证码校验。
code_from_redis() {
  "${P}/runtime/redis/redis-cli" -p 16379 --no-auth-warning GET "captcha_codes:$1" 2>/dev/null |
    tr -d '"' | tr -d '\r\n'
}

login_one admin     3 "管理员"
login_one doctor01  2 "医生"
login_one patient01 1 "患者"
