#!/usr/bin/env bash
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
echo "=== 后端建立的 MySQL 连接 ==="
ss -tnp 2>/dev/null | grep -E ':(13306|3306)\b' | head -20
echo "=== 后端进程 ==="
pgrep -af 'ruoyi-admin.jar' | head -3
echo "=== app/ 与 config/ 两份 yml 是否一致 ==="
ls -la "${PREFIX}/app/application-desktop.yml" "${PREFIX}/config/application-desktop.yml" 2>&1
echo "--- app/ 的 datasource 段 ---"
sed -n '/datasource/,/^spring\.\|^[a-z]/p' "${PREFIX}/app/application-desktop.yml" 2>/dev/null | head -20
echo "=== 后端日志里的登录痕迹 ==="
grep -h -E '登录|login|HikariPool|jdbcUrl' "${PREFIX}"/data/logs/sys-*.log 2>/dev/null | tail -15
