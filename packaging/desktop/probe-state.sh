#!/usr/bin/env bash
# probe-state.sh — 定位 502 与端口漂移原因
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"

echo "=== 代理环境变量 ==="
env | grep -iE 'proxy' || echo "  (无)"
echo "--- /etc/environment ---"
cat /etc/environment 2>/dev/null || true

echo "=== 单元状态 ==="
for u in meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend; do
    printf '  %-22s %-10s %s\n' "$u" "$(systemctl is-active "$u.service" 2>&1)" "$(systemctl show -p NRestarts --value "$u.service" 2>/dev/null)"
done

echo "=== 后端端口文件 ==="
cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "  (缺失)"

echo "=== 监听 ==="
ss -ltnp 2>/dev/null | grep -E 'java|mysqld|fisco|redis' || true

echo "=== curl 直连（绕过代理）==="
PORT="$(cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "")"
if [[ -n "${PORT}" ]]; then
    curl --noproxy '*' -s -o /dev/null -w '  /            -> %{http_code}\n' -m 5 "http://127.0.0.1:${PORT}/"
    curl --noproxy '*' -s -o /dev/null -w '  /captchaImage-> %{http_code}\n' -m 5 "http://127.0.0.1:${PORT}/captchaImage"
    echo "--- 首页前 200 字节 ---"
    curl --noproxy '*' -s -m 5 "http://127.0.0.1:${PORT}/" | head -c 200; echo
fi

echo "=== 后端日志尾部 ==="
journalctl -u meditrust-backend -n 30 --no-pager 2>&1 | tail -30
