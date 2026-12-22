#!/usr/bin/env bash
# 下载 FISCO BCOS 2.9.1 二进制与 build_chain.sh（仅用于重建被误删的节点）
set -euo pipefail
D=/home/zheng/fisco-dl
mkdir -p "$D"
cd "$D"

if [[ ! -s fisco-bcos.tar.gz ]]; then
    echo "[dl] fisco-bcos.tar.gz ..."
    curl -fL --retry 3 -o fisco-bcos.tar.gz \
        https://github.com/FISCO-BCOS/FISCO-BCOS/releases/download/v2.9.1/fisco-bcos.tar.gz
fi

if [[ ! -s build_chain.sh ]]; then
    echo "[dl] build_chain.sh ..."
    curl -fL --retry 3 -o build_chain.sh \
        https://github.com/FISCO-BCOS/FISCO-BCOS/releases/download/v2.9.1/build_chain.sh
    chmod +x build_chain.sh
fi

tar -xzf fisco-bcos.tar.gz
chmod +x fisco-bcos
ls -la
./fisco-bcos -v
