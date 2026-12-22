#!/usr/bin/env bash
# install-units.sh — 渲染并安装 systemd 单元到 /etc/systemd/system
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
SRC="${PREFIX}/systemd"
DST="/etc/systemd/system"
[[ ${EUID} -eq 0 ]] || { echo "ERROR: 需要 root 权限安装 systemd 单元（sudo $0）。" >&2; exit 1; }
mkdir -p "${DST}"
for f in "${SRC}"/*; do
    base="$(basename "$f")"
    sed "s|@PREFIX@|${PREFIX}|g" "$f" > "${DST}/${base}"
    chmod 0644 "${DST}/${base}"
done

# config/meditrust.env 里的 ${PREFIX} 不是 shell 展开而是占位，必须在这里渲染，
# 否则 systemd EnvironmentFile 会读到字面量 "${PREFIX}/data"。
ENV_FILE="${PREFIX}/config/meditrust.env"
if [[ -f "${ENV_FILE}" ]]; then
    sed -i "s|\${PREFIX}|${PREFIX}|g" "${ENV_FILE}"
    echo "已渲染 ${ENV_FILE}"
fi

# config/my.cnf 必须随包分发并在安装时渲染；它不能只由初始化脚本临时生成，
# 否则重装/清理后单元里的 --defaults-file 会指向不存在的文件（mysqld 起不来、
# 连 mysql 客户端都会报 "Failed to open required defaults file"）。
MYSQL_PORT="$(sed -n 's/^MYSQL_PORT=//p' "${ENV_FILE}" 2>/dev/null | head -1)"
MYSQL_PORT="${MYSQL_PORT:-13306}"
if [[ -f "${PREFIX}/config/my.cnf" ]]; then
    sed -i "s|@PREFIX@|${PREFIX}|g; s|@MYSQL_PORT@|${MYSQL_PORT}|g" "${PREFIX}/config/my.cnf"
    chmod 0644 "${PREFIX}/config/my.cnf"
    echo "已渲染 ${PREFIX}/config/my.cnf（port=${MYSQL_PORT}）"
else
    echo "WARN: 缺少 ${PREFIX}/config/my.cnf 模板" >&2
fi

systemctl daemon-reload
echo "已安装 meditrust systemd 单元（前缀 ${PREFIX}）。"
