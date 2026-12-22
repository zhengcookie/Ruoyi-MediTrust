#!/usr/bin/env bash
# syntax-check.sh — 对发行包与 packaging 下的所有 shell 脚本做 bash -n 语法检查
set -uo pipefail
ROOT="${1:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust}"
FAIL=0
mapfile -t FILES < <(
    find "${ROOT}/packaging/desktop" -name '*.sh' -type f
    find "${ROOT}/build/desktop/MediTrust" -name '*.sh' -type f
)
echo "共 ${#FILES[@]} 个脚本"
for f in "${FILES[@]}"; do
    if ! err="$(bash -n "$f" 2>&1)"; then
        echo "[FAIL] $f"
        echo "$err" | head -3 | sed 's/^/       /'
        FAIL=$((FAIL + 1))
    fi
done
if [[ ${FAIL} -eq 0 ]]; then echo "全部通过"; else echo "失败 ${FAIL} 个"; fi
exit $(( FAIL > 255 ? 255 : FAIL ))
