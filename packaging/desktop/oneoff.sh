#!/usr/bin/env bash
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
echo "=== config ==="; ls -la "${PREFIX}/config"
echo "=== 单元里的 defaults-file ==="; grep -h 'defaults-file' /etc/systemd/system/meditrust-mysql.service
