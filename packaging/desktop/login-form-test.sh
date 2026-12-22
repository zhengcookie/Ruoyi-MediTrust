#!/usr/bin/env bash
# login-form-test.sh — 用 form 参数登录（/login 是 @RequestMapping + 普通参数，不是 @RequestBody）
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
export no_proxy="127.0.0.1,localhost"; export NO_PROXY="${no_proxy}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY
PORT="$(cat "${PREFIX}/data/run/backend.port")"
BASE="http://127.0.0.1:${PORT}"
[[ -f "${PREFIX}/data/secrets/meditrust.env" ]] && . "${PREFIX}/data/secrets/meditrust.env"
MY="${PREFIX}/runtime/mysql/mysql"; SOCK="${PREFIX}/data/run/mysqld.sock"
q() { "${MY}" --defaults-file="${PREFIX}/config/my.cnf" -S "${SOCK}" -uroot -p"${DB_PASSWORD:-}" meditrust -N -e "$1" 2>&1 | grep -v '^mysql: \[Warning\]'; }

echo "=== sys_role ==="; q "SELECT role_id,role_name,role_key,status FROM sys_role"
echo "=== sys_user_role ==="; q "SELECT user_id,role_id FROM sys_user_role"
echo "=== medical_user_profile 行数 ==="; q "SELECT COUNT(*) FROM medical_user_profile"

try_login() {
    local user="$1" pw="$2" utype="$3"
    local cap uuid code
    cap="$(curl -s -m 8 "${BASE}/captchaImage")"
    uuid="$(echo "${cap}" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')"
    code="$("${PREFIX}/runtime/redis/redis-cli" -p 16379 get "captcha_codes:${uuid}" 2>/dev/null | tr -d '"')"
    echo "--- 登录 ${user} (userType=${utype}) code=${code}"
    curl -s -m 10 -X POST "${BASE}/login" \
        -d "userName=${user}&password=${pw}&userType=${utype}&code=${code}&uuid=${uuid}" | head -c 400
    echo
}
try_login admin admin123 3
try_login ry admin123 3
