#!/usr/bin/env bash
# deploy-contracts.sh — 重新部署 MedicalPlatform 并注册三个演示身份，使链上 userId 与 info.id 对齐。
#
# 背景（必读）：
#   后端 login 把「链上 userId」当作 info 表主键来查库（见 BlockServiceImpl.register 注释，
#   185-198 行：「ID 必须与链上同源」）。种子 `upgrade_t98_demo_accounts.sql` 里的 info.id 是
#   doctor01=1、patient01=2、admin=3，因此链上注册顺序也必须是 医生 → 患者 → 管理员，
#   契约 userIdCounter 从 1 开始自增，才能让两侧序号对上。
#
#   链上身份名用 info.name（doctor01/patient01/admin），不是 real_name（李医生/张小明/系统管理员）。
#   `medical_user_profile.chain_identity_name` 存的就是 info.name 快照（BlockServiceImpl:246）。
#
# 幂等前提：本脚本会先重新部署 MedicalPlatform（全新 userIdCounter），
# 因此它会覆盖 application-desktop.yml 里的 asset 地址，并在 deployment.json 里留痕。
set -uo pipefail

WORK="${WORK:-/root/fisco-console}"
C="${WORK}/console"
PKG="${MEDITRUST_PREFIX:-/opt/meditrust}"
YML="${PKG}/app/application-desktop.yml"
CNF="${PKG}/config/my.cnf"
ENVF="${PKG}/data/secrets/meditrust.env"
YML_SRC=/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/packaging/desktop/config/application-desktop.yml
YML_BUILD=/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust/app/application-desktop.yml

export JAVA_HOME="${PKG}/runtime/jre"
export PATH="${JAVA_HOME}/bin:${PATH}"
export LANG=C.UTF-8 LC_ALL=C.UTF-8

console_deploy() {
  ( cd "${C}" && timeout 300 bash console.sh deploy "$1" 2>&1 )
}

console_call() {
  local addr="$1"; shift
  ( cd "${C}" && timeout 180 bash console.sh call MedicalPlatform "${addr}" "$@" 2>&1 )
}

# 从 console 输出里取 "Return values:(N)" 的数字
ret_uint() { sed -n 's/.*Return values:*(\([0-9][0-9]*\)).*/\1/p' | tail -1; }

echo "=== 1. 重新部署 MedicalPlatform ==="
OUT=$(console_deploy MedicalPlatform)
ASSET=$(printf '%s\n' "${OUT}" | sed -n 's/^contract address: *\(0x[0-9a-fA-F]*\).*/\1/p' | tail -1)
TX=$(printf '%s\n' "${OUT}" | sed -n 's/^transaction hash: *\(0x[0-9a-fA-F]*\).*/\1/p' | tail -1)
if [[ -z "${ASSET}" ]]; then
  echo "[fail] 部署失败，console 输出："
  printf '%s\n' "${OUT}" | tail -30
  exit 1
fi
echo "[ok] asset=${ASSET} tx=${TX}"

EVIDENCE=$(sed -n 's/^ *evidence: *"\(0x[0-9a-fA-F]*\)".*/\1/p' "${YML}" | head -1)
# 清空演示链（chain-reset）后 yml 里留的是已失效的旧地址，必须强制重部署，否则存证会打到不存在的合约
if [[ "${FORCE_EVIDENCE:-0}" == "1" ]]; then
  EVIDENCE=""
fi
if [[ -z "${EVIDENCE}" ]]; then
  echo "=== 1b. 同时部署 MedicalEvidence（缺地址或强制重部署）==="
  OUT2=$(console_deploy MedicalEvidence)
  EVIDENCE=$(printf '%s\n' "${OUT2}" | sed -n 's/^contract address: *\(0x[0-9a-fA-F]*\).*/\1/p' | tail -1)
fi
echo "[ok] evidence=${EVIDENCE}"

echo "=== 2. 写入 asset/evidence 地址（部署目录 + Windows 源 + Windows 发行包）==="
for f in "${YML}" "${YML_SRC}" "${YML_BUILD}"; do
  [[ -f "${f}" ]] || continue
  sed -i -E "s#^(\s*asset: *)\"0x[0-9a-fA-F]*\"#\1\"${ASSET}\"#" "${f}"
  sed -i -E "s#^(\s*evidence: *)\"0x[0-9a-fA-F]*\"#\1\"${EVIDENCE}\"#" "${f}"
  echo "  updated ${f}"
done

echo "=== 3. 按 info.id 顺序在链上注册（doctor01→1, patient01→2, admin→3）==="
register_as() { # $1=name $2=gender $3=age $4=userType
  local name="$1" uid
  uid=$(console_call "${ASSET}" getUserId "\"${name}\"" | ret_uint)
  if [[ -n "${uid}" && "${uid}" != "0" ]]; then
    echo "  ${name} 已存在，chainUserId=${uid}"
    return 0
  fi
  console_call "${ASSET}" register "\"${name}\"" "\"$2\"" "$3" "$4" "\"${name}@demo.local\"" >/dev/null
  uid=$(console_call "${ASSET}" getUserId "\"${name}\"" | ret_uint)
  echo "  ${name} 注册完成，chainUserId=${uid}"
}

# 顺序不能改：合约 userIdCounter 从 1 自增，必须先医生、再患者、最后管理员
register_as doctor01  男 38 2
register_as patient01 男 29 1
register_as admin     男 30 2

D=$(console_call "${ASSET}" getUserId '"doctor01"'  | ret_uint)
P=$(console_call "${ASSET}" getUserId '"patient01"' | ret_uint)
A=$(console_call "${ASSET}" getUserId '"admin"'     | ret_uint)
echo "[ids] doctor01=${D} patient01=${P} admin=${A}"

if [[ "${D}" != "1" || "${P}" != "2" || "${A}" != "3" ]]; then
  echo "[warn] 链上 id 与 info.id 不一致（期望 1/2/3）。login 依赖两侧同源，请核对后重跑本脚本（会重新部署）。"
fi

echo "=== 4. 回填 medical_user_profile（sys_user_id 是主键，不是 user_id）==="
set -a; . "${ENVF}"; set +a
mysql_cli() { "${PKG}/runtime/mysql/mysql" --defaults-file="${CNF}" -uroot -p"${DB_PASSWORD}" meditrust -N -B -e "$1" 2>/dev/null; }

mysql_cli "UPDATE medical_user_profile SET chain_user_id=${A}, chain_identity_name='admin'     WHERE sys_user_id=1;"
mysql_cli "UPDATE medical_user_profile SET chain_user_id=${D}, chain_identity_name='doctor01'  WHERE sys_user_id=100;"
mysql_cli "UPDATE medical_user_profile SET chain_user_id=${P}, chain_identity_name='patient01' WHERE sys_user_id=101;"
mysql_cli "SELECT sys_user_id, info_id, medical_role, real_name, chain_user_id, chain_identity_name FROM medical_user_profile ORDER BY sys_user_id;"

echo "=== 5. 持久化链上事实 ==="
cat > "${PKG}/data/fisco/deployment.json" <<EOF
{
  "groupId": 1,
  "deployedAt": "$(date -Iseconds)",
  "medicalPlatform": "${ASSET}",
  "medicalPlatformDeployTx": "${TX}",
  "medicalEvidence": "${EVIDENCE}",
  "demoChainUsers": { "admin": ${A}, "doctor01": ${D}, "patient01": ${P} }
}
EOF
echo "[ok] ${PKG}/data/fisco/deployment.json"
cat "${PKG}/data/fisco/deployment.json"
