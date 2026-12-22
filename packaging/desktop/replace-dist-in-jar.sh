#!/usr/bin/env bash
# replace-dist-in-jar.sh — 用新的 app/dist 替换 jar 内 BOOT-INF/classes/static，
# 先删旧目录再写入，避免旧 chunk 残留导致体积膨胀、缓存错乱。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
JAR="${PREFIX}/app/ruoyi-admin.jar"
DIST="${PREFIX}/app/dist"

[[ -d "${DIST}" ]] || { echo "缺少 ${DIST}" >&2; exit 1; }
command -v jar >/dev/null || { echo "缺少 jar 工具" >&2; exit 1; }
command -v zip  >/dev/null || DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends zip >/dev/null

cp -a "${JAR}" "${JAR}.bak-$(date +%Y%m%d%H%M%S)"

echo "[dist] 删除 jar 内旧 static"
zip -q -d "${JAR}" 'BOOT-INF/classes/static/*' >/dev/null 2>&1 || true

STAGE="$(mktemp -d)"
trap 'rm -rf "${STAGE}"' EXIT
mkdir -p "${STAGE}/BOOT-INF/classes/static"
cp -a "${DIST}/." "${STAGE}/BOOT-INF/classes/static/"
(cd "${STAGE}" && jar uf "${JAR}" BOOT-INF/classes/static)

echo "[dist] 完成。jar=$(du -h "${JAR}" | cut -f1) static=$(unzip -l "${JAR}" 2>/dev/null | grep -c 'BOOT-INF/classes/static/' || echo '?') 项"
