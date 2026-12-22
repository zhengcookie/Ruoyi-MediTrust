#!/usr/bin/env bash
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
echo "=== runtime/mysql ==="
ls -la "${PREFIX}/runtime/mysql" 2>&1 | head -20
echo "=== 可执行文件 ==="
find "${PREFIX}/runtime/mysql" -maxdepth 2 -type f -perm -u+x 2>/dev/null | head -20
echo "=== run 目录 ==="
ls -la "${PREFIX}/data/run" 2>&1
