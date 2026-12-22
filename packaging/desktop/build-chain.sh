#!/usr/bin/env bash
# build-chain.sh — 在 MediTrust 发行版内下载 FISCO-BCOS 2.9.1 并生成单节点链，
# 然后按发行包契约铺到 runtime/fisco-node 与 data/fisco、app/conf。
# 幂等：已存在链数据则跳过（链数据不可重建，重建会换掉全部证书与账本）。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
BIN="${PREFIX}/runtime/fisco-node/fisco-bcos"
WORK="/root/fisco-build"
VER="2.9.1"
BASE="https://github.com/FISCO-BCOS/FISCO-BCOS/releases/download/v${VER}"

mkdir -p "$(dirname "${BIN}")" "${WORK}"

fetch() {
    local url="$1" out="$2"
    if [[ -s "${out}" ]]; then echo "  已存在 $(basename "${out}")"; return 0; fi
    if curl -fsSL --retry 2 -m 180 "${url}" -o "${out}"; then return 0; fi
    echo "  直连失败，尝试本机代理 127.0.0.1:7897"
    curl -fsSL --retry 2 -m 180 -x http://127.0.0.1:7897 "${url}" -o "${out}"
}

echo "[chain] 下载 fisco-bcos ${VER}"
fetch "${BASE}/fisco-bcos.tar.gz" "${WORK}/fisco-bcos.tar.gz"
if [[ ! -x "${BIN}" ]]; then
    tar -xzf "${WORK}/fisco-bcos.tar.gz" -C "${WORK}"
    install -m 0755 "${WORK}/fisco-bcos" "${BIN}"
fi
"${BIN}" -v | head -3

if [[ -f "${PREFIX}/data/fisco/config.ini" ]]; then
    echo "[chain] 已存在链数据，跳过建链"
    exit 0
fi

echo "[chain] 下载 build_chain.sh"
fetch "${BASE}/build_chain.sh" "${WORK}/build_chain.sh"
chmod +x "${WORK}/build_chain.sh"

echo "[chain] 生成单节点链"
cd "${WORK}"
rm -rf fisco-built
# -o 与 cwd 拼接，因此必须在 WORK 下用相对名；目标目录不能预先存在。
bash "${WORK}/build_chain.sh" -l 127.0.0.1:1 -p 30300,20200,8545 -e "${BIN}" -o fisco-built -C 1

NODE="${WORK}/fisco-built/127.0.0.1/node0"
SDK="${WORK}/fisco-built/127.0.0.1/sdk"
[[ -d "${NODE}" ]] || { echo "建链失败：缺少 ${NODE}" >&2; exit 1; }

echo "[chain] 铺到 ${PREFIX}"
mkdir -p "${PREFIX}/data/fisco/conf" "${PREFIX}/data/fisco/data" "${PREFIX}/app/conf"
cp -a "${NODE}/config.ini" "${PREFIX}/data/fisco/config.ini"
cp -a "${NODE}/conf/." "${PREFIX}/data/fisco/conf/"
cp -a "${NODE}/data/." "${PREFIX}/data/fisco/data/" 2>/dev/null || true
cp -a "${SDK}/ca.crt" "${PREFIX}/app/conf/ca.crt"
cp -a "${SDK}/sdk.crt" "${PREFIX}/app/conf/sdk.crt"
cp -a "${SDK}/sdk.key" "${PREFIX}/app/conf/sdk.key"
# 另存一份到 data/fisco/sdk：install-package.sh 重装 app/ 时用它还原 SDK 证书，
# 避免把链证书覆盖成发行包里携带的旧证书。
mkdir -p "${PREFIX}/data/fisco/sdk"
cp -a "${SDK}/ca.crt" "${SDK}/sdk.crt" "${SDK}/sdk.key" "${PREFIX}/data/fisco/sdk/"

# 只监听回环：桌面端不应把链端口暴露到局域网
sed -i -E "s|^(channel_listen_ip=).*|\1127.0.0.1|" "${PREFIX}/data/fisco/config.ini" || true
sed -i -E "s|^(jsonrpc_listen_ip=).*|\1127.0.0.1|" "${PREFIX}/data/fisco/config.ini" || true

echo "[chain] 结果"
grep -nE 'listen_ip|listen_port|\[p2p\]|\[rpc\]|\[channel\]' "${PREFIX}/data/fisco/config.ini" | head -20
ls "${PREFIX}/data/fisco" "${PREFIX}/app/conf"
