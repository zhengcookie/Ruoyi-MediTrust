#!/usr/bin/env bash
set -uo pipefail
echo "=== /home/ruoyi/logs ==="
ls -la /home/ruoyi/logs 2>&1 | head -12
echo "=== 错误日志尾部 ==="
for f in /home/ruoyi/logs/*error*.log; do
    [[ -f "$f" ]] || continue
    echo "--- $(basename "$f")"
    grep -v '^\s*at ' "$f" | tail -20
done
echo "=== 信息日志里的登录行 ==="
for f in /home/ruoyi/logs/*info*.log; do
    [[ -f "$f" ]] || continue
    echo "--- $(basename "$f")"
    grep -aE '登录|login|密码|用户' "$f" | tail -12
done
