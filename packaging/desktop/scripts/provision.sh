#!/usr/bin/env bash
# provision.sh — 首次安装时的一次性准备（幂等，可重复执行）
#   1) 生成密钥到 data/secrets/meditrust.env
#   2) 初始化 MySQL 数据目录并导入种子
#   3) 铺开链骨架（离线机器上没有 console/solc，合约必须预先部署好随包携带）
# 由启动器在 install 阶段调用；start-all.sh 保持「只做入口」的职责不变。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# 运行期目录必须在任何服务启动之前建好：mysqld 的 secure-file-priv（data/uploads）
# 在启动时会 realpath()，目录不存在直接退出；redis 的 dir 不存在会 "Can't chdir"；
# 后端写日志/上传/端口文件也依赖 data/{logs,uploads,run}。
mkdir -p "${PREFIX}/data/mysql" "${PREFIX}/data/redis" "${PREFIX}/data/run" \
         "${PREFIX}/data/logs" "${PREFIX}/data/uploads" "${PREFIX}/data/secrets"

# 从 Windows（DrvFs/9p）拷进来的文件默认是 777：MySQL 会因此直接忽略 my.cnf
# （"World-writable config file is ignored"），sshd 也会拒绝读 777 的密钥文件。
# 这里在进入初始化流程之前统一收紧权限。
chmod 700 "${PREFIX}/data/secrets" 2>/dev/null || true
chmod 600 "${PREFIX}"/data/secrets/*.env 2>/dev/null || true
chmod 600 "${PREFIX}"/config/*.env 2>/dev/null || true
chmod 644 "${PREFIX}"/config/*.yml "${PREFIX}"/config/redis.conf 2>/dev/null || true
find "${PREFIX}/scripts" -type f -name '*.sh' -exec chmod 755 {} + 2>/dev/null || true
chmod 755 "${PREFIX}/MediTrust.sh" 2>/dev/null || true

echo "[provision] 1/3 密钥"
bash "${HERE}/gen-secrets.sh"

echo "[provision] 2/3 数据库"
bash "${HERE}/init-db.sh"

echo "[provision] 3/3 链骨架"
FISCO="${PREFIX}/data/fisco"
SEED="${PREFIX}/runtime/fisco-seed"
if [[ -d "${FISCO}/conf" ]]; then
  echo "  链配置已存在，跳过（升级不覆盖 data/）"
else
  if [[ ! -d "${SEED}" ]]; then
    echo "  缺少 ${SEED}，链将以空配置启动（需手工 deploy-contracts.sh）" >&2
  else
    mkdir -p "${FISCO}"
    cp -a "${SEED}/." "${FISCO}/"
    echo "  已从 runtime/fisco-seed 铺开（含已部署合约与三身份注册）"
  fi
fi
mkdir -p "${FISCO}/log" "${FISCO}/data"

echo "[provision] 完成"
