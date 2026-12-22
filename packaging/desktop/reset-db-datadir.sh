#!/usr/bin/env bash
# reset-db-datadir.sh — 清理上次初始化失败残留（my.cnf 曾放在 datadir 内导致中止）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
rm -rf "${PREFIX}/data/mysql"
mkdir -p "${PREFIX}/data/mysql"
ls -la "${PREFIX}/data/mysql"
