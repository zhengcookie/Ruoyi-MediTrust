#!/usr/bin/env bash
# fix-chain-listen.sh — 把 FISCO 的监听地址收敛到回环（幂等）。
# build_chain.sh 生成的 config.ini 里键是缩进的，因此必须允许前导空白。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
INI="${PREFIX}/data/fisco/config.ini"
[[ -f "${INI}" ]] || { echo "缺少 ${INI}" >&2; exit 1; }

sed -i -E "s|^([[:space:]]*)channel_listen_ip=.*|\1channel_listen_ip=127.0.0.1|" "${INI}"
sed -i -E "s|^([[:space:]]*)jsonrpc_listen_ip=.*|\1jsonrpc_listen_ip=127.0.0.1|" "${INI}"
sed -i -E "s|^([[:space:]]*)listen_ip=.*|\1listen_ip=127.0.0.1|" "${INI}"

echo "[chain] 监听地址："
grep -nE 'listen_ip|listen_port' "${INI}"
