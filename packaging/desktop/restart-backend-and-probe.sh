#!/usr/bin/env bash
# restart-backend-and-probe.sh — 重启后端并验证静态前端与验证码
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
export no_proxy="127.0.0.1,localhost"; export NO_PROXY="${no_proxy}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY

echo "=== app/dist ==="
ls "${PREFIX}/app/dist" 2>/dev/null | head -8 || echo "  (缺 app/dist)"

echo "=== 重启后端 ==="
systemctl restart meditrust-backend.service
PORT_FILE="${PREFIX}/data/run/backend.port"
for i in $(seq 1 120); do
    PORT="$(cat "${PORT_FILE}" 2>/dev/null || echo "")"
    [[ -n "${PORT}" ]] && curl -fsS -m 2 -o /dev/null "http://127.0.0.1:${PORT}/" 2>/dev/null && break
    sleep 1
done
PORT="$(cat "${PORT_FILE}" 2>/dev/null || echo "")"
echo "  端口=${PORT} 等待=${i}s"
[[ -n "${PORT}" ]] || { echo "无端口，退出"; journalctl -u meditrust-backend -n 25 --no-pager; exit 1; }
BASE="http://127.0.0.1:${PORT}"

probe() {
    local path="$1" name="$2"
    local code
    code="$(curl -s -o /tmp/p.out -w '%{http_code}' -m 6 "${BASE}${path}")"
    printf '  %-24s HTTP %s  %s\n' "${name}" "${code}" "$(head -c 120 /tmp/p.out | tr -d '\n')"
}
echo "=== 冒烟 ==="
probe /index.html "静态首页"
probe /captchaImage "图形验证码"
probe /assets "静态资源目录"

echo "=== 前端文件是否真的可读 ==="
curl -s -m 5 "${BASE}/index.html" | head -c 200; echo
