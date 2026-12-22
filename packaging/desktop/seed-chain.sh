#!/usr/bin/env bash
# seed-chain.sh — 把「刚重置完、合约已部署、三身份已注册」的链快照固化进发行包。
#
# 为什么需要：桌面版第一次启动时没有 FISCO console（48 MB，需要下载），也没有 solc，
# 无法在离线机器上部署合约。因此发行包直接携带一份**已初始化**的链骨架：
#   runtime/fisco-seed/{config.ini, conf/, sdk/, data/group1, deployment.json}
# provision.sh 在 data/fisco/conf 不存在时把它铺开，节点启动后即为 block 0x5、
# 三身份可登录、存证合约地址可用。
#
# 用法（WSL 内 root，且要求链刚跑过 reset-demo.sh 处于干净状态）：
#   bash seed-chain.sh
set -euo pipefail
P="${MEDITRUST_PREFIX:-/opt/meditrust}"
SRC="${P}/data/fisco"
DST="${PKG:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust/runtime/fisco-seed}"

[[ -d "${SRC}/conf" ]] || { echo "缺少 ${SRC}/conf，先跑一次 reset-demo.sh" >&2; exit 1; }
[[ -f "${SRC}/deployment.json" ]] || { echo "缺少 deployment.json（合约未部署？）" >&2; exit 1; }

echo "[seed] 检查链状态"
curl -s -m 3 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getTotalTransactionCount","params":[1],"id":1}' | sed 's/^/  /'
echo

rm -rf "${DST}"
mkdir -p "${DST}"
for item in config.ini conf sdk data deployment.json; do
  [[ -e "${SRC}/${item}" ]] || continue
  cp -a "${SRC}/${item}" "${DST}/"
done
mkdir -p "${DST}/log"

echo "[seed] 产物 ${DST}  $(du -sh "${DST}" | cut -f1)"
find "${DST}" -maxdepth 2 -mindepth 1 | sed 's|'"${DST}"'|  |' | head -20
