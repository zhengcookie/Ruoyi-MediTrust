#!/usr/bin/env bash
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
echo "=== logs 目录 ==="
ls -la "${PREFIX}/data/logs" 2>&1 | head -15
echo "=== 最近错误 ==="
for f in "${PREFIX}"/data/logs/*error*.log; do
    [[ -f "$f" ]] || continue
    echo "--- $(basename "$f")"
    tail -40 "$f" | grep -v '^\s*at ' | tail -15
done
echo "=== 最近信息（含登录） ==="
for f in "${PREFIX}"/data/logs/*info*.log; do
    [[ -f "$f" ]] || continue
    echo "--- $(basename "$f")"
    grep -aE '登录|login|用户|密码' "$f" | tail -10
done
