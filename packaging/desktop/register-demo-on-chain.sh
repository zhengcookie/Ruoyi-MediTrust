#!/usr/bin/env bash
# register-demo-on-chain.sh — 在新链上注册三个演示医疗身份，并把链上用户 ID 写回 medical_user_profile.chain_user_id。
# 幂等：nameToUserId 已存在时 getUserId 返回非 0，跳过 register。
#
# 用法（WSL 内 root）：bash register-demo-on-chain.sh
set -uo pipefail

WORK="${WORK:-/root/fisco-console}"
C="${WORK}/console"
PKG="${MEDITRUST_PREFIX:-/opt/meditrust}"
ENVF="${PKG}/data/secrets/meditrust.env"
CNF="${PKG}/config/my.cnf"
YML="${PKG}/app/application-desktop.yml"

export JAVA_HOME="${PKG}/runtime/jre"
export PATH="${JAVA_HOME}/bin:${PATH}"

ADDR=$(sed -n 's/^ *asset: *"\(0x[0-9a-fA-F]*\)".*/\1/p' "${YML}" | head -1)
if [[ -z "${ADDR}" ]]; then
  echo "[reg] 无法从 ${YML} 解析 fisco.contractAddress.asset" >&2
  exit 1
fi
echo "[reg] MedicalPlatform = ${ADDR}"

console_call() {
  ( cd "${C}" && timeout 180 bash console.sh call MedicalPlatform "${ADDR}" "$@" 2>&1 |
    grep -Ev '^\s*$|transaction hash|currentAccount|^#|^Note' )
}

get_uid() {
  local name="$1"
  ( cd "${C}" && timeout 180 bash console.sh call MedicalPlatform "${ADDR}" getUserId "\"${name}\"" 2>&1 |
    grep -Eo '^[0-9]+$|return code: [0-9]+' | grep -Eo '[0-9]+' | tail -1 )
}

register_one() {
  local name="$1" gender="$2" age="$3" utype="$4"
  local uid
  uid=$(get_uid "${name}")
  if [[ -n "${uid}" && "${uid}" != "0" ]]; then
    echo "[reg] ${name} 已存在，chainUserId=${uid}"
    echo "${uid}"
    return 0
  fi
  console_call register "\"${name}\"" "\"${gender}\"" "${age}" "${utype}" "\"${name// /_}@demo.local\"" >/dev/null
  uid=$(get_uid "${name}")
  echo "[reg] ${name} 注册完成，chainUserId=${uid}" >&2
  echo "${uid}"
}

A_UID=$(register_one "系统管理员" "男" 30 2)
D_UID=$(register_one "李医生"     "男" 38 2)
P_UID=$(register_one "张小明"     "男" 29 1)

echo "[reg] 系统管理员=${A_UID} 李医生=${D_UID} 张小明=${P_UID}"

set -a
# shellcheck disable=SC1090
. "${ENVF}"
set +a
mysql_cli() { "${PKG}/runtime/mysql/mysql" --defaults-file="${CNF}" -uroot -p"${DB_PASSWORD}" meditrust -N -B -e "$1"; }

mysql_cli "UPDATE medical_user_profile SET chain_user_id=${A_UID} WHERE user_id=3;"
mysql_cli "UPDATE medical_user_profile SET chain_user_id=${D_UID} WHERE user_id=100;"
mysql_cli "UPDATE medical_user_profile SET chain_user_id=${P_UID} WHERE user_id=101;"

echo "[reg] medical_user_profile 现状："
mysql_cli "SELECT user_id, info_id, medical_role, real_name, chain_user_id, status FROM medical_user_profile ORDER BY user_id;"

# 把链上事实持久化，供后续重启/排障核对（合约地址在 application-desktop.yml 里也有）
cat > "${PKG}/data/fisco/deployment.json" <<EOF
{
  "chainId": 1,
  "groupId": 1,
  "deployedAt": "$(date -Iseconds)",
  "medicalPlatform": "${ADDR}",
  "medicalEvidence": "$(sed -n 's/^ *evidence: *"\(0x[0-9a-fA-F]*\)".*/\1/p' "${YML}" | head -1)",
  "demoChainUsers": { "admin": ${A_UID}, "doctor01": ${D_UID}, "patient01": ${P_UID} }
}
EOF
echo "[reg] 已写 ${PKG}/data/fisco/deployment.json"
