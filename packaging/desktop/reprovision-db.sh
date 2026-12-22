#!/usr/bin/env bash
# reprovision-db.sh — 清掉数据库与种子标记后重跑 provision（开发期反复验证用）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
pkill -f "runtime/mysql/mysqld" 2>/dev/null || true
sleep 2
rm -rf "${PREFIX}/data/mysql"
mkdir -p "${PREFIX}/data/mysql"
rm -f "${PREFIX}/data/.seeded"
rm -f "${PREFIX}/config/my.cnf"
echo "[reprovision] 已清理 datadir 与 .seeded，重跑 provision"
bash "${PREFIX}/scripts/provision.sh"
