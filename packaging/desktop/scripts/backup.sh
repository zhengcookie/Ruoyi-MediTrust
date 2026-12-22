#!/usr/bin/env bash
# backup.sh — 备份持久化数据（data/ 目录），带时间戳
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
BACKUP_DIR="${1:-${PREFIX}/backups}"
mkdir -p "${BACKUP_DIR}"
ts="$(date +%Y%m%d_%H%M%S)"
tar -czf "${BACKUP_DIR}/meditrust-data_${ts}.tar.gz" -C "${PREFIX}" data
echo "已备份到 ${BACKUP_DIR}/meditrust-data_${ts}.tar.gz"
