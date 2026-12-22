#!/usr/bin/env bash
# start-all.sh — MediTrust 统一服务入口（Linux 原生与 WSL2 共用）
# 只做入口：交给 systemd 管理服务，自己不起后台进程。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
if [[ ! -f "${PREFIX}/config/meditrust.env" ]]; then
    echo "ERROR: 未找到 ${PREFIX}/config/meditrust.env，请先执行 ${PREFIX}/scripts/assemble.sh 或重新解压发行包。" >&2
    exit 1
fi
set -a; source "${PREFIX}/config/meditrust.env"; set +a

if ! systemctl list-unit-files 'meditrust.target' >/dev/null 2>&1 || ! systemctl cat meditrust.target >/dev/null 2>&1; then
    echo "ERROR: 未安装 systemd 单元，请先执行 ${PREFIX}/scripts/install-units.sh。" >&2
    exit 1
fi

echo "[meditrust] 启动 meditrust.target ..."
systemctl start meditrust.target

if ! "${PREFIX}/scripts/healthcheck.sh"; then
    # 只报"健康检查未通过"等于把真正的原因（端口被占 / 配置缺失 / 崩溃栈）留给用户自己挖。
    # 这里把每个未 active 单元的最近日志直接打出来。
    echo "ERROR: 健康检查未通过。未运行单元的最近日志：" >&2
    for u in meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend; do
        systemctl is-active --quiet "${u}.service" && continue
        echo "--- ${u} ---" >&2
        systemctl --no-pager -l status "${u}.service" 2>&1 | tail -n 10 | sed 's/^/    /' >&2
    done
    exit 1
fi

PORT_FILE="${PREFIX}/data/run/backend.port"
PORT="$(cat "${PORT_FILE}" 2>/dev/null || echo "")"
if [[ -z "${PORT}" ]]; then
    echo "ERROR: 未读取到后端端口文件 ${PORT_FILE}。" >&2
    exit 1
fi
echo "[meditrust] 就绪: http://127.0.0.1:${PORT}/"
