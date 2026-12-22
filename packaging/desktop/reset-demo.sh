#!/usr/bin/env bash
# reset-demo.sh — 把演示环境一键还原到「答辩开场」的干净状态。
#
# 做四件事：
#   1. 清空业务数据（预约、病历、版本链、存证记录、授权），保留账号与机构科室；
#   2. 清空演示链（删除节点 group_data_path，重启后从 genesis 重建 → 块高归零、失败交易归零）；
#   3. 重新部署 MedicalPlatform + MedicalEvidence，并按 医生→患者→管理员 顺序重注册链上身份；
#   4. 重启后端，跑一遍三身份登录校验。
#
# 注意：第 2 步会丢失链上全部历史。演示包里这是期望行为；真实数据请勿用本脚本。
#
# 用法（WSL 内 root）：
#   bash reset-demo.sh              # 重置并校验登录
#   bash reset-demo.sh --with-flow  # 重置后再跑一遍完整演示剧情（demo-flow.sh）
set -uo pipefail

P="${MEDITRUST_PREFIX:-/opt/meditrust}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CNF="${P}/config/my.cnf"
ENVF="${P}/data/secrets/meditrust.env"
PORTF="${P}/data/run/backend.port"
WITH_FLOW=0
[[ "${1:-}" == "--with-flow" ]] && WITH_FLOW=1

set -a; . "${ENVF}"; set +a
SQL() { "${P}/runtime/mysql/mysql" --defaults-file="${CNF}" -uroot -p"${DB_PASSWORD}" meditrust -N -B -e "$1" 2>/dev/null; }

echo "== 1. 停后端与节点 =="
systemctl stop meditrust-backend.service 2>/dev/null
systemctl stop meditrust-fisco.service 2>/dev/null
for i in $(seq 1 30); do
  ss -lnt 2>/dev/null | grep -q ':20200 ' || break
  sleep 1
done
echo "  backend/fisco 已停"

echo "== 2. 清空业务数据 =="
SQL "SET FOREIGN_KEY_CHECKS=0;
     TRUNCATE TABLE medical_record_evidence;
     TRUNCATE TABLE medical_record_version;
     TRUNCATE TABLE medical_record_authorization;
     TRUNCATE TABLE medical_record;
     TRUNCATE TABLE appointments;
     SET FOREIGN_KEY_CHECKS=1;"
echo "  appointments=$(SQL "SELECT COUNT(*) FROM appointments;") medical_record=$(SQL "SELECT COUNT(*) FROM medical_record;") evidence=$(SQL "SELECT COUNT(*) FROM medical_record_evidence;")"

echo "== 3. 清空演示链并从 genesis 重建 =="
rm -rf "${P}/data/fisco/data"
rm -rf "${P}/data/fisco/log"
mkdir -p "${P}/data/fisco/data" "${P}/data/fisco/log"
systemctl start meditrust-fisco.service
ok=0
for i in $(seq 1 60); do
  if curl -s -m 2 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
       -d '{"jsonrpc":"2.0","method":"getBlockNumber","params":[1],"id":1}' | grep -q '"result"'; then
    ok=1; break
  fi
  sleep 1
done
if [[ ${ok} -eq 1 ]]; then
  echo "  节点已就绪：$(curl -s -m 3 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' -d '{"jsonrpc":"2.0","method":"getBlockNumber","params":[1],"id":1}')"
else
  echo "  [fail] 节点 60s 未就绪，查看 journalctl -u meditrust-fisco -n 50"
  exit 1
fi

echo "== 4. 重新部署合约并重注册链上身份 =="
rm -f "${P}/data/fisco/deployment.json"
FORCE_EVIDENCE=1 bash "${HERE}/deploy-contracts.sh" || { echo "  [fail] 合约部署失败"; exit 1; }

echo "== 5. 启动后端并校验登录 =="
systemctl start meditrust-backend.service
ok=0
for i in $(seq 1 90); do
  if curl -s -m 2 "http://127.0.0.1:$(cat "${PORTF}" 2>/dev/null || echo 0)/captchaImage" 2>/dev/null | grep -q '"uuid"'; then ok=1; break; fi
  sleep 1
done
[[ ${ok} -eq 1 ]] || { echo "  [fail] 后端 90s 未就绪，查看 journalctl -u meditrust-backend -n 80"; exit 1; }
bash "${HERE}/login-all-demos.sh" || { echo "  [fail] 三身份登录未全通"; exit 1; }

echo "== 6. 链上初始状态 =="
curl -s -m 3 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getTotalTransactionCount","params":[1],"id":1}'; echo

if [[ ${WITH_FLOW} -eq 1 ]]; then
  echo "== 7. 跑一遍完整演示剧情 =="
  bash "${HERE}/demo-flow.sh"
fi

echo "== 演示环境已重置 =="
