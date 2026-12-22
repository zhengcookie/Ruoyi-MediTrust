#!/usr/bin/env bash
# check-port.sh <port> <name>
# 专用固定端口启动前检查：端口被占用则明确报错并退出，不自动换端口。
set -euo pipefail
port="${1:?usage: check-port.sh <port> <name>}"
name="${2:-service}"

if command -v ss >/dev/null 2>&1 && ss -ltnH "sport = :${port}" 2>/dev/null | grep -q .; then
    echo "ERROR: ${name} 所需端口 ${port} 已被占用，MediTrust 不会自动更换该端口。" >&2
    echo "       请释放端口或修改 config/meditrust.env 中的端口配置后重试。" >&2
    command -v ss >/dev/null 2>&1 && ss -ltnp "sport = :${port}" 2>/dev/null | sed 's/^/       /' >&2 || true
    exit 1
fi
