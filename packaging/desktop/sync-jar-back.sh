#!/usr/bin/env bash
# sync-jar-back.sh — 把已嵌入前端的 jar 同步回 Windows 发行包目录，作为唯一真源。
# 否则 install-package.sh 每次都会用 build 里的旧 jar 覆盖掉已嵌入的版本，
# 导致 /index.html 又变 404（这个坑已真实踩过一次）。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
SRC="${PREFIX}/app/ruoyi-admin.jar"
DST_DIR=/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust/app
cp -a "${SRC}" "${DST_DIR}/ruoyi-admin.jar"
echo "[sync] 已回写 $(basename "${DST_DIR}/ruoyi-admin.jar")  大小=$(du -h "${DST_DIR}/ruoyi-admin.jar" | cut -f1)"
echo "[sync] sha256=$(sha256sum "${SRC}" | cut -d' ' -f1)"
echo "[sync] static 条目=$(jar tf "${SRC}" | grep -c 'BOOT-INF/classes/static/')"
