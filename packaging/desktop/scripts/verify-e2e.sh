#!/usr/bin/env bash
# verify-e2e.sh — 单次 wsl 会话内完成「启动 + 健康检查 + 端到端验收」。
#
# 必须一次跑完：WSL 发行版在没有常驻进程时会自动关闭，分多次调用会看到
# 服务"莫名其妙全停了"（这正是 manager.sh 存在的原因）。
#
# 退出码：0 = 全部断言通过；非 0 = 断言失败条数（上限 255）。
# 早先这脚本只有 curl + head 打印、退出码恒 0，等于没有验收能力；
# 现在每条都落到 check()，失败会计数并影响退出码。
set -uo pipefail
P="${MEDITRUST_PREFIX:-/opt/meditrust}"
set -a; source "${P}/config/meditrust.env"; source "${P}/data/secrets/meditrust.env"; set +a
MY="${P}/runtime/mysql/mysql"
SOCK="${P}/data/run/mysqld.sock"
RCLI="${P}/runtime/redis/redis-cli"
FAIL=0

check() {   # check <描述> <命令...>
    local desc="$1"; shift
    if "$@" >/dev/null 2>&1; then echo "  [ok]   ${desc}"; else echo "  [FAIL] ${desc}"; FAIL=$((FAIL+1)); fi
}
check_eq() { # check_eq <描述> <期望> <实际>
    if [[ "$2" == "$3" ]]; then echo "  [ok]   $1"; else echo "  [FAIL] $1 （期望 $2，实际 $3）"; FAIL=$((FAIL+1)); fi
}

echo "==== A. 启动 ===="
if bash "${P}/scripts/start-all.sh" >/tmp/start-all.log 2>&1; then
    echo "  [ok]   start-all 通过"
    tail -5 /tmp/start-all.log | sed 's/^/    /'
else
    echo "  [FAIL] start-all 未通过"; tail -12 /tmp/start-all.log | sed 's/^/    /'; FAIL=$((FAIL+1))
fi
PORT="$(cat "${P}/data/run/backend.port" 2>/dev/null || echo)"
echo "PORT=${PORT}"
[[ -n "${PORT}" ]] || { echo "无法读取端口，终止"; exit 1; }
BASE="http://127.0.0.1:${PORT}"

echo
echo "==== B. 前端首页 ===="
# 用 -f：4xx/5xx 直接算失败，不再"打印一个 500 也算跑过"
HTTP="$(curl -sf --noproxy '*' -o /tmp/index.html -w '%{http_code}' "${BASE}/index.html" 2>/dev/null || echo 000)"
check_eq "GET /index.html 返回 200" "200" "${HTTP}"
grep -o '<title>[^<]*</title>' /tmp/index.html 2>/dev/null | head -1 | sed 's/^/  /'
check "首页标题含「云链·医问」" grep -q '云链·医问' /tmp/index.html
check "首页引用了打包后的 assets" grep -q 'assets/' /tmp/index.html

echo
echo "==== C. 演示账号与身份绑定 ===="
"${MY}" --socket="${SOCK}" -u root -p"${DB_PASSWORD}" -N -B meditrust \
  -e "select user_name, nick_name, status, del_flag from sys_user order by user_id limit 12;" 2>/dev/null | sed 's/^/  /'
for u in admin doctor01 patient01; do
    n="$("${MY}" --socket="${SOCK}" -u root -p"${DB_PASSWORD}" -N -B meditrust \
        -e "select count(*) from sys_user where user_name='${u}' and del_flag='0';" 2>/dev/null)"
    check_eq "账号 ${u} 存在且未删除" "1" "${n:-0}"
done
BIND="$("${MY}" --socket="${SOCK}" -u root -p"${DB_PASSWORD}" -N -B meditrust \
    -e "select count(*) from medical_user_profile where info_id in (9001,9002,9003);" 2>/dev/null)"
check_eq "三个演示身份绑定到 9001-9003" "3" "${BIND:-0}"

echo
echo "==== D. 验证码 ===="
CAP="$(curl -s --noproxy '*' "${BASE}/captchaImage")"
echo "  $(echo "${CAP}" | head -c 120)…"
UUID="$(echo "${CAP}" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')"
check "captchaImage 返回 uuid" test -n "${UUID}"
CODE="$("${RCLI}" -p "${REDIS_PORT}" get "captcha_codes:${UUID}" 2>/dev/null | tr -d '"')"
echo "  uuid=${UUID:0:12}… code=${CODE:-（空，可能验证码已关闭）}"
check "验证码写入 Redis" test -n "${CODE}"

echo
echo "==== E. 登录 ===="
# BlockController.login 是**表单参数**绑定（userName/userType/password/code/uuid），不是 JSON body；
# 发 JSON 会让 userName 为 null，直接返回「用户名或密码错误」。
LOGIN="$(curl -s --noproxy '*' -X POST "${BASE}/login" \
  --data-urlencode "userName=admin" --data-urlencode "userType=3" \
  --data-urlencode "password=admin123" --data-urlencode "code=${CODE}" \
  --data-urlencode "uuid=${UUID}")"
echo "  $(echo "${LOGIN}" | head -c 260)…"
TOKEN="$(echo "${LOGIN}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')"
check "管理员登录返回 token" test -n "${TOKEN}"

echo
echo "==== F. 链状态 ===="
CHAIN="$(curl -s --noproxy '*' -X POST "http://127.0.0.1:${FISCO_JSONRPC_PORT:-8545}" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getTotalTransactionCount","params":[1],"id":1}' 2>/dev/null)"
echo "  ${CHAIN}"
check "链 JSON-RPC 返回区块号" grep -q '"blockNumber"' <<<"${CHAIN}"

echo "==== G. 带 token 取用户信息 ===="
INFO="$(curl -s --noproxy '*' "${BASE}/getInfo" -H "Authorization: Bearer ${TOKEN}")"
echo "  $(echo "${INFO}" | head -c 300)…"
check "getInfo 返回 200" grep -q '"code":200' <<<"${INFO}"
check "getInfo 返回 admin" grep -q '"admin"' <<<"${INFO}"

echo "==== H. 前端路由（hash 模式 fallback） ===="
HTTP2="$(curl -s --noproxy '*' -o /dev/null -w '%{http_code}' "${BASE}/index.html" 2>/dev/null || echo 000)"
check_eq "/index.html 可直接刷新" "200" "${HTTP2}"

echo
if [[ ${FAIL} -eq 0 ]]; then
    echo "==== e2e 全部通过 ===="
    exit 0
fi
echo "==== e2e 失败 ${FAIL} 项 ===="
exit $(( FAIL > 255 ? 255 : FAIL ))
