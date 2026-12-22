#!/usr/bin/env bash
# fetch-console.sh — 下载 FISCO-BCOS 2.9.1 console 并配置成指向本机新链。
# console 自带 solcJ，可直接编译并部署 .sol，不需要另装 solc。
set -euo pipefail

WORK="${WORK:-/root/fisco-console}"
URL="${CONSOLE_URL:-https://github.com/FISCO-BCOS/console/releases/download/v2.9.1/console.tar.gz}"
PKG="${MEDITRUST_PREFIX:-/opt/meditrust}"

mkdir -p "${WORK}"
cd "${WORK}"

if [[ ! -f console.tar.gz ]]; then
  echo "[console] 下载 ${URL}"
  curl -fL --retry 3 --connect-timeout 20 -o console.tar.gz "${URL}"
fi
echo "[console] 包大小 $(du -h console.tar.gz | cut -f1)"

if [[ ! -d console ]]; then
  tar -xzf console.tar.gz
fi
# 发行包可能的顶层目录名有 console/ 或 console-2.9.1/
if [[ ! -d console ]] && [[ -d console-2.9.1 ]]; then
  mv console-2.9.1 console
fi

CONF="${WORK}/console/conf"
mkdir -p "${CONF}"
cp -f "${PKG}/data/fisco/sdk/ca.crt" "${CONF}/ca.crt"
cp -f "${PKG}/data/fisco/sdk/sdk.crt" "${CONF}/sdk.crt"
cp -f "${PKG}/data/fisco/sdk/sdk.key" "${CONF}/sdk.key"

cat > "${CONF}/config.toml" <<'EOF'
[cryptoMaterial]
certPath = "conf"

[network]
peers=["127.0.0.1:20200"]

[account]
keyStoreDir = "account"
accountFileFormat = "pem"
accountAddress = ""

[threadPool]
channelProcessorThreadSize = "16"
receiptProcessorThreadSize = "16"
maxBlockingQueueSize = "102400"
EOF

echo "[console] 版本自检"
ls "${WORK}/console" | head -20
