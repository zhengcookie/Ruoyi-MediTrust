#!/usr/bin/env bash
# bring-up.sh — 装单元并首次拉起全部服务，打印状态与关键日志
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"

if ! command -v ss >/dev/null 2>&1; then
    echo "[bring-up] 安装 iproute2（check-port.sh 依赖 ss）"
    apt-get install -y --no-install-recommends iproute2 >/dev/null 2>&1 || true
fi

echo "[bring-up] 安装 systemd 单元"
bash "${PREFIX}/scripts/install-units.sh"

echo "[bring-up] 启动 meditrust.target"
bash "${PREFIX}/scripts/start-all.sh"
rc=$?
echo "[bring-up] start-all.sh exit=${rc}"

echo "[bring-up] 单元状态"
for u in meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend; do
    printf '  %-22s %s\n' "$u" "$(systemctl is-active "$u.service" 2>&1)"
done

echo "[bring-up] 端口"
ss -ltnp 2>/dev/null | grep -E ':(13306|16379|20200|8545)\b' || echo "  (无匹配监听)"

echo "[bring-up] 后端端口文件"
cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "  (缺失)"

echo "[bring-up] 最近日志"
journalctl -u 'meditrust-*' -n 40 --no-pager 2>&1 | tail -40
exit "${rc}"
