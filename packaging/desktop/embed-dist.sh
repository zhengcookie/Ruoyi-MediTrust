#!/usr/bin/env bash
# embed-dist.sh — 把 app/dist 打进 ruoyi-admin.jar 的 BOOT-INF/classes/static/。
# 为什么不用 spring.web.resources.static-locations：RuoYi 的 ResourcesConfig 已注册
# /profile/** 与 /swagger-ui/** 两条 handler，yml 里的 static-locations 在该环境下
# 没有生效（/index.html 仍 404）。把产物放进 jar 是 RuoYi 的标准部署方式，最稳。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
JAR="${PREFIX}/app/ruoyi-admin.jar"
DIST="${PREFIX}/app/dist"
[[ -f "${JAR}" ]] || { echo "缺少 ${JAR}" >&2; exit 1; }
[[ -d "${DIST}" ]] || { echo "缺少 ${DIST}" >&2; exit 1; }

if ! command -v jar >/dev/null 2>&1; then
    echo "[dist] 安装 openjdk-11-jdk-headless（提供 jar 工具）"
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openjdk-11-jdk-headless >/dev/null
fi

STAGE="$(mktemp -d)"
trap 'rm -rf "${STAGE}"' EXIT
mkdir -p "${STAGE}/BOOT-INF/classes/static"
cp -a "${DIST}/." "${STAGE}/BOOT-INF/classes/static/"

echo "[dist] 测试 BOOT-INF/classes/static 大小：$(du -sh "${STAGE}/BOOT-INF/classes/static" | cut -f1)"
cp -a "${JAR}" "${JAR}.bak-$(date +%Y%m%d%H%M%S)"
(cd "${STAGE}" && jar uf "${JAR}" BOOT-INF/classes/static)
echo "[dist] 已嵌入，jar 现在：$(du -h "${JAR}" | cut -f1)"
