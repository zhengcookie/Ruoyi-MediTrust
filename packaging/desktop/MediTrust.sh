#!/usr/bin/env bash
# MediTrust.sh — Linux 桌面/终端统一启动入口（同一份脚本供 Linux 原生与 WSL2 使用）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"

# 首次启动：跑一次幂等的 provision（生成密钥 / 初始化数据库 / 建链骨架）。
# 只 touch 标记是不够的——那样数据库从未初始化过，后端起来也会连不上库。
if [[ ! -f "${PREFIX}/data/.initialized" ]]; then
    echo "[MediTrust] 首次启动：正在准备运行环境（密钥 / 数据库 / 链骨架）……"
    mkdir -p "${PREFIX}/data"
    if [[ -x "${PREFIX}/scripts/provision.sh" ]]; then
        "${PREFIX}/scripts/provision.sh"
    else
        echo "ERROR: 未找到 ${PREFIX}/scripts/provision.sh，发行包不完整。" >&2
        exit 1
    fi
    touch "${PREFIX}/data/.initialized"
fi

# Linux 原生安装：首启时把桌面快捷方式注册到当前用户（WSL 里没有桌面会话，跳过）。
# 这样"从终端跑一次"就等于完成注册，满足安装后能在应用菜单/桌面找到入口的要求。
if [[ -z "${WSL_DISTRO_NAME:-}" && "${EUID}" -ne 0 && -x "${PREFIX}/scripts/install-desktop.sh" ]]; then
    "${PREFIX}/scripts/install-desktop.sh" >/dev/null 2>&1 || true
fi

if ! "${PREFIX}/scripts/start-all.sh"; then
    echo "ERROR: 服务启动失败。排查：${PREFIX}/data/logs/ 与 journalctl -u meditrust-backend" >&2
    exit 1
fi

PORT="$(cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "")"
if [[ -z "${PORT}" ]]; then
    echo "ERROR: 未读取到后端端口文件 ${PREFIX}/data/run/backend.port。" >&2
    exit 1
fi
URL="http://127.0.0.1:${PORT}/index.html"
if command -v xdg-open >/dev/null 2>&1 && [[ -n "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]]; then
    xdg-open "${URL}" >/dev/null 2>&1 &
fi
echo "[MediTrust] 已就绪：${URL}"
