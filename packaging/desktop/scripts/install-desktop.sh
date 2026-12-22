#!/usr/bin/env bash
# install-desktop.sh — 注册当前用户的桌面快捷方式（Linux 安装时调用）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
DESKTOP_DIR="$(xdg-user-dir DESKTOP 2>/dev/null || echo "$HOME/Desktop")"
mkdir -p "${APPS_DIR}" "${DESKTOP_DIR}"
DESKTOP_FILE="${APPS_DIR}/meditrust.desktop"
sed -e "s|@PREFIX@|${PREFIX}|g" "${PREFIX}/desktop/MediTrust.desktop" > "${DESKTOP_FILE}"
chmod +x "${DESKTOP_FILE}"
cp "${DESKTOP_FILE}" "${DESKTOP_DIR}/MediTrust.desktop"
chmod +x "${DESKTOP_DIR}/MediTrust.desktop"
chmod +x "${PREFIX}/MediTrust.sh"
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "${APPS_DIR}" >/dev/null 2>&1 || true
echo "已注册桌面快捷方式：${DESKTOP_FILE}"
