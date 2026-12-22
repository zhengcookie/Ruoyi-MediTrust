#!/usr/bin/env bash
# build-node.sh — 用 build_chain.sh 生成单节点链，并整理成发行包布局
#   runtime/fisco-node/fisco-bcos        节点二进制
#   data/fisco/{config.ini,conf/,data/}  节点工作目录
#   app/conf/{ca.crt,sdk.crt,sdk.key}    与本次链匹配的 SDK 证书
set -euo pipefail
DL=/home/zheng/fisco-dl
OUT=/home/zheng/fisco-built
PKG=/home/zheng/pkg

case "$OUT:$PKG" in
    /home/zheng/fisco-built:/home/zheng/pkg) ;;
    *) echo "拒绝对非预期路径操作: $OUT $PKG" >&2; exit 1 ;;
esac
rm -rf "$OUT" "$PKG"
mkdir -p "$PKG"   # OUT 由 build_chain.sh 自行创建（它拒绝已存在的目标目录）

# build_chain.sh 的 -o 会与当前目录拼接，因此先 cd 到目标父目录再用相对名
cd /home/zheng
echo "[build] 生成单节点链 ..."
bash "$DL/build_chain.sh" -l 127.0.0.1:1 -p 30300,20200,8545 -e "$DL/fisco-bcos" -o fisco-built -C 1

NODE="$OUT/127.0.0.1/node0"
[[ -d "$NODE" ]] || { echo "未生成节点目录: $NODE" >&2; exit 1; }

echo "[build] 整理发行包布局 ..."
mkdir -p "$PKG/runtime/fisco-node" "$PKG/data/fisco" "$PKG/app/conf"
cp -a "$DL/fisco-bcos" "$PKG/runtime/fisco-node/fisco-bcos"
cp -a "$NODE/config.ini" "$PKG/data/fisco/config.ini"

# 桌面端只允许本机访问：channel 与 JSON-RPC 一律绑回环（P2P 仍需对外监听）
sed -i \
    -e 's/^\( *channel_listen_ip *=\).*/\1 127.0.0.1/' \
    -e 's/^\( *jsonrpc_listen_ip *=\).*/\1 127.0.0.1/' \
    "$PKG/data/fisco/config.ini"
grep -nE 'listen_ip|listen_port' "$PKG/data/fisco/config.ini"

cp -a "$NODE/conf" "$PKG/data/fisco/conf"
mkdir -p "$PKG/data/fisco/data"
cp -a "$NODE/conf/ca.crt" "$PKG/app/conf/ca.crt"
cp -a "$OUT/127.0.0.1/sdk/sdk.crt" "$PKG/app/conf/sdk.crt"
cp -a "$OUT/127.0.0.1/sdk/sdk.key" "$PKG/app/conf/sdk.key"

echo "[build] 结果："
find "$PKG" -maxdepth 4 -type f | sort
