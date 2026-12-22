#!/usr/bin/env bash
# stop-all.sh — 按 后端 → FISCO → Redis → MySQL 顺序停止
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
echo "[meditrust] 停止后端 ..."
systemctl stop meditrust-backend.service 2>/dev/null || true
echo "[meditrust] 停止 FISCO ..."
systemctl stop meditrust-fisco.service 2>/dev/null || true
echo "[meditrust] 停止 Redis ..."
systemctl stop meditrust-redis.service 2>/dev/null || true
echo "[meditrust] 停止 MySQL ..."
systemctl stop meditrust-mysql.service 2>/dev/null || true
rm -f "${PREFIX}/data/run/backend.port"
echo "[meditrust] 已停止。"
