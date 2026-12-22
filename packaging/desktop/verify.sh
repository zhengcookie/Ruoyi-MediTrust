#!/usr/bin/env bash
# verify.sh — 等待后端 HTTP 就绪并做冒烟探测
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
# 本机回环请求不能走 Windows 的代理（WSL mirrored 模式下 127.0.0.1 共享宿主），
# 否则 curl 会拿到代理返回的 502/301。
export no_proxy="127.0.0.1,localhost"
export NO_PROXY="${no_proxy}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY
PORT_FILE="${PREFIX}/data/run/backend.port"
PORT="$(cat "${PORT_FILE}" 2>/dev/null || echo "")"
[[ -n "${PORT}" ]] || { echo "无端口文件" >&2; exit 1; }
BASE="http://127.0.0.1:${PORT}"
echo "[verify] 等待 ${BASE} 就绪（最多 180s）"
for i in $(seq 1 180); do
    if curl -fsS -m 2 -o /dev/null "${BASE}/" 2>/dev/null; then echo "  就绪（${i}s）"; break; fi
    sleep 1
done

probe() {
    local path="$1" name="$2"
    local code
    code="$(curl -s -o /tmp/probe.out -w '%{http_code}' -m 5 "${BASE}${path}")"
    printf '  %-28s HTTP %s  %s\n' "${name}" "${code}" "$(head -c 160 /tmp/probe.out | tr -d '\n')"
}

echo "[verify] 冒烟探测"
probe / "首页"
probe /captchaImage "图形验证码"
probe /login "登录页(SPA 路由)"

echo "[verify] 首页首行（判断是否 SPA）"
curl -s -m 5 "${BASE}/" | head -c 300; echo

echo "[verify] 单元状态"
for u in meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend; do
    printf '  %-22s %s\n' "$u" "$(systemctl is-active "$u.service" 2>&1)"
done
