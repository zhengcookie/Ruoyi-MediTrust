#!/usr/bin/env bash
# reembed-dist.sh — 把外部 app/dist 重新嵌入 jar 的 BOOT-INF/classes/static。
#
# 与 replace-dist-in-jar.sh 的区别：本脚本只用 zip/unzip（打包环境里 runtime/jre 不含
# JDK 的 jar 工具，无法用 `jar uf`），因此可在最终发行包里脱机执行。
#
# 用法（WSL 内 root）：
#   bash reembed-dist.sh                      # 默认用 /opt/meditrust/app/dist
#   SRC=/path/to/dist bash reembed-dist.sh    # 指定新产物（通常是 Windows 侧 ruoyi-web-vue3-ts/dist）
set -euo pipefail

P="${MEDITRUST_PREFIX:-/opt/meditrust}"
JAR="${P}/app/ruoyi-admin.jar"
SRC="${SRC:-${P}/app/dist}"

[[ -d "${SRC}" ]] || { echo "缺少 dist 目录 ${SRC}" >&2; exit 1; }
[[ -f "${SRC}/index.html" ]] || { echo "${SRC} 下没有 index.html" >&2; exit 1; }
[[ -f "${JAR}" ]] || { echo "缺少 ${JAR}" >&2; exit 1; }
command -v zip >/dev/null || { echo "缺少 zip 工具" >&2; exit 1; }

cp -a "${JAR}" "${JAR}.bak-$(date +%Y%m%d%H%M%S)"

echo "[1/4] 同步 dist 到 ${P}/app/dist"
if [[ "${SRC}" != "${P}/app/dist" ]]; then
  rm -rf "${P}/app/dist"
  mkdir -p "${P}/app/dist"
  cp -a "${SRC}/." "${P}/app/dist/"
fi

echo "[2/4] 删除 jar 内旧 static"
zip -q -d "${JAR}" 'BOOT-INF/classes/static/*' >/dev/null 2>&1 || true

echo "[3/4] 写入新 static"
STAGE="$(mktemp -d)"
trap 'rm -rf "${STAGE}"' EXIT
mkdir -p "${STAGE}/BOOT-INF/classes/static"
cp -a "${P}/app/dist/." "${STAGE}/BOOT-INF/classes/static/"
( cd "${STAGE}" && zip -q -r -X "${JAR}" BOOT-INF/classes/static >/dev/null )

echo "[4/4] 校验"
echo "  jar=$(du -h "${JAR}" | cut -f1)"
echo "  static 条目=$(unzip -l "${JAR}" 2>/dev/null | grep -c 'BOOT-INF/classes/static/' || echo '?')"
unzip -l "${JAR}" 2>/dev/null | grep -E 'static/index.html' || { echo "  [fail] index.html 未进入 jar"; exit 1; }
