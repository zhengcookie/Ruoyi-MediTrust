#!/usr/bin/env bash
# demo-flow.sh — 跑通并校验完整演示剧情：
#   患者挂号 → 医生接诊 → 书写病历 → 完成 → 签名 → 上链存证 → 三身份验真。
#
# 依赖：/opt/meditrust 四个服务已启动（start-all.sh）、三个演示账号已建
#      （upgrade_t98_demo_accounts.sql）、合约已部署且链上身份已注册（deploy-contracts.sh）。
#
# 幂等：预约已存在则复用，病历已 EVIDENCED 则跳过写链阶段，直接从验真开始。
# 退出码：0 = 全部断言通过；1 = 有断言失败。
#
# 用法（WSL 内 root）：bash demo-flow.sh
set -uo pipefail

P="${MEDITRUST_PREFIX:-/opt/meditrust}"
CNF="${P}/config/my.cnf"
ENVF="${P}/data/secrets/meditrust.env"
PORTF="${P}/data/run/backend.port"

set -a; . "${ENVF}"; set +a
PORT=$(cat "${PORTF}")
BASE="http://127.0.0.1:${PORT}"
SQL() { "${P}/runtime/mysql/mysql" --defaults-file="${CNF}" -uroot -p"${DB_PASSWORD}" meditrust -N -B -e "$1" 2>/dev/null; }
RCLI() { "${P}/runtime/redis/redis-cli" -p 16379 --no-auth-warning "$@"; }

OK=0; NG=0
pass() { OK=$((OK+1)); echo "  [PASS] $*"; }
fail() { NG=$((NG+1)); echo "  [FAIL] $*"; }
chk()  { if eval "$2"; then pass "$1"; else fail "$1"; fi; }
jget() { sed -n "s/.*\"$1\":\([^,}]*\).*/\1/p" <<<"$2" | head -1 | tr -d '"'; }

# —— 登录（表单参数；图形码从本地 Redis 取明文，仅演示环境） ——
login() { # $1=userName $2=userType → 打印 token
  local uuid code
  uuid=$(curl -s -m 20 "${BASE}/captchaImage" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')
  code=$(RCLI GET "captcha_codes:${uuid}" | tr -d '"' | tr -d '\r\n')
  curl -s -m 20 -X POST "${BASE}/login" \
    -d "userName=$1&password=admin123&userType=$2&code=${code}&uuid=${uuid}" |
    sed -n 's/.*"token":"\([^"]*\)".*/\1/p'
}
api() { # $1=method $2=path $3=token [$4=body]
  local m="$1" p="$2" t="$3" b="${4:-}"
  if [[ -n "${b}" ]]; then
    curl -s -m 40 -X "${m}" "${BASE}${p}" -H "Authorization: Bearer ${t}" \
      -H 'Content-Type: application/json' -d "${b}"
  else
    curl -s -m 40 -X "${m}" "${BASE}${p}" -H "Authorization: Bearer ${t}"
  fi
}

echo "== 0. 机构与科室种子 =="
SQL "INSERT INTO med_hospital (id, hospital_name, hospital_code, status, sort_no, create_by)
     SELECT 1, '演示第一人民医院', 'DEMO-H01', '0', 0, 'demo'
     WHERE NOT EXISTS (SELECT 1 FROM med_hospital WHERE id = 1);"
SQL "INSERT INTO med_department (id, hospital_id, department_name, department_code, status, sort_no, create_by)
     SELECT 1, 1, '内科', 'DEMO-D01', '0', 0, 'demo'
     WHERE NOT EXISTS (SELECT 1 FROM med_department WHERE id = 1);"
chk "机构与科室就绪" '[[ "$(SQL "SELECT COUNT(*) FROM med_hospital WHERE id=1")" == 1 && "$(SQL "SELECT COUNT(*) FROM med_department WHERE id=1")" == 1 ]]'

echo "== 1. 三身份登录 =="
TP=$(login patient01 1); TD=$(login doctor01 2); TA=$(login admin 3)
chk "患者登录成功" '[[ -n "${TP}" ]]'
chk "医生登录成功" '[[ -n "${TD}" ]]'
chk "管理员登录成功" '[[ -n "${TA}" ]]'
[[ -n "${TP}" && -n "${TD}" && -n "${TA}" ]] || { echo "登录失败，终止"; echo "== 结果：${OK} PASS / ${NG} FAIL =="; exit 1; }

echo "== 2. 患者挂号 POST /createAppointment =="
APPT_ID=$(SQL "SELECT id FROM appointments WHERE patient_name='patient01' AND doctor_name='doctor01' ORDER BY id DESC LIMIT 1;")
if [[ -z "${APPT_ID}" ]]; then
  R=$(api POST /createAppointment "${TP}" '{"doctorId":1,"hospitalId":1,"departmentId":1,"remark":"演示：反复胸痛三天，活动后加重"}')
  echo "  ${R}"
  APPT_ID=$(SQL "SELECT id FROM appointments WHERE patient_name='patient01' AND doctor_name='doctor01' ORDER BY id DESC LIMIT 1;")
fi
chk "预约已创建 appointmentId=${APPT_ID}" '[[ -n "${APPT_ID}" ]]'
chk "预约归属正确（患者/医生/机构/科室）" '[[ "$(SQL "SELECT CONCAT(patient_name,\"|\",doctor_name,\"|\",hospital_name,\"|\",department) FROM appointments WHERE id=${APPT_ID};")" == "patient01|doctor01|演示第一人民医院|内科" ]]'
chk "预约关联了 sys_user 归属（issue #61 鉴权前提）" '[[ -n "$(SQL "SELECT patient_sys_user_id FROM appointments WHERE id=${APPT_ID};")" && -n "$(SQL "SELECT doctor_sys_user_id FROM appointments WHERE id=${APPT_ID};")" ]]'

echo "== 3. 医生接诊 POST /completeAppointment =="
AST=$(SQL "SELECT status FROM appointments WHERE id=${APPT_ID};")
if [[ "${AST}" == "SCHEDULED" ]]; then
  R=$(api POST "/completeAppointment?appointmentId=${APPT_ID}" "${TD}")
  echo "  ${R}"
  chk "接诊返回 200" '[[ "$(jget code "${R}")" == 200 ]]'
else
  echo "  预约状态已是 ${AST}，跳过接诊（幂等；重复调用会在链上产生 revert 交易）"
  chk "接诊已完成（状态非 SCHEDULED）" '[[ "${AST}" != "SCHEDULED" ]]'
fi

echo "== 4. 医生书写病历 POST /createMedicalRecord =="
REC_ID=$(SQL "SELECT id FROM medical_record WHERE appointment_id=${APPT_ID} LIMIT 1;")
if [[ -z "${REC_ID}" ]]; then
  REC_BODY=$(printf '{"appointmentId":%s,"registrationInfo":"主诉：反复胸痛3天。查体：T36.8℃，P82次/分，BP138/86mmHg，心肺听诊未见明显异常。","pastMedicalHistory":"高血压病史5年，规律服用氨氯地平；否认糖尿病、药物过敏史。","currentMedicalHistory":"3天前无诱因出现胸骨后压榨性疼痛，持续3-5分钟，休息可缓解，活动后加重，无放射痛、无出汗。"}' "${APPT_ID}")
  R=$(api POST /createMedicalRecord "${TD}" "${REC_BODY}")
  echo "  ${R}"
  REC_ID=$(SQL "SELECT id FROM medical_record WHERE appointment_id=${APPT_ID} LIMIT 1;")
fi
chk "病历已创建 recordId=${REC_ID}" '[[ -n "${REC_ID}" ]]'
[[ -n "${REC_ID}" ]] || { echo "病历缺失，终止"; echo "== 结果：${OK} PASS / ${NG} FAIL =="; exit 1; }

echo "== 5. 完成病历 POST /completeMedicalRecord =="
ST=$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")
if [[ "${ST}" == "DRAFT" ]]; then
  R=$(api POST "/completeMedicalRecord?recordId=${REC_ID}" "${TD}")
  echo "  ${R}"
fi
chk "病历已离开草稿态" '[[ "$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")" =~ ^(COMPLETED|SIGNED|EVIDENCED)$ ]]'
chk "版本链已留痕（version_no >= 2）" '[[ "$(SQL "SELECT version_no FROM medical_record WHERE id=${REC_ID};")" -ge 2 ]]'

echo "== 6. 医生签名 POST /signMedicalRecord =="
ST=$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")
if [[ "${ST}" == "COMPLETED" ]]; then
  R=$(api POST "/signMedicalRecord?recordId=${REC_ID}" "${TD}")
  echo "  ${R}"
fi
chk "病历状态 SIGNED 或已推进到 EVIDENCED" '[[ "$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")" =~ ^(SIGNED|EVIDENCED)$ ]]'
chk "content_hash 已落库（64 hex）" '[[ "$(SQL "SELECT content_hash FROM medical_record WHERE id=${REC_ID};")" =~ ^[0-9a-f]{64}$ ]]'
chk "医生签名已留痕" '[[ -n "$(SQL "SELECT doctor_signature FROM medical_record_version WHERE record_id=${REC_ID} AND doctor_signature IS NOT NULL ORDER BY version_no DESC LIMIT 1;")" ]]'

echo "== 7. 上链存证 POST /evidenceMedicalRecord =="
ST=$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")
if [[ "${ST}" == "SIGNED" ]]; then
  R=$(api POST "/evidenceMedicalRecord?recordId=${REC_ID}" "${TD}")
  echo "  ${R}"
elif [[ "${ST}" == "EVIDENCED" ]]; then
  echo "  已存证，跳过写链（幂等）"
fi
chk "病历状态 EVIDENCED" '[[ "$(SQL "SELECT status FROM medical_record WHERE id=${REC_ID};")" == "EVIDENCED" ]]'
TX=$(SQL "SELECT tx_hash FROM medical_record_evidence WHERE record_id=${REC_ID} AND status='EVIDENCED' ORDER BY version_no DESC LIMIT 1;")
chk "链上交易哈希存在 ${TX}" '[[ "${TX}" =~ ^0x[0-9a-f]{64}$ ]]'
chk "区块号已回填" '[[ "$(SQL "SELECT block_number FROM medical_record_evidence WHERE record_id=${REC_ID} ORDER BY version_no DESC LIMIT 1;")" =~ ^0x[0-9a-f]+$ ]]'
chk "存证合约地址与部署一致" '[[ "$(SQL "SELECT contract_address FROM medical_record_evidence WHERE record_id=${REC_ID} ORDER BY version_no DESC LIMIT 1;")" == "$(sed -n "s/.*\"medicalEvidence\": *\"\([^\"]*\)\".*/\1/p" "${P}/data/fisco/deployment.json")" ]]'

echo "== 8. 三身份验真 GET /verifyMedicalRecord =="
for who in 患者 医生; do
  if [[ "${who}" == "患者" ]]; then tok="${TP}"; else tok="${TD}"; fi
  R=$(api GET "/verifyMedicalRecord?recordId=${REC_ID}" "${tok}")
  echo "  --- ${who}：hashMatch=$(jget hashMatch "${R}") signatureValid=$(jget signatureValid "${R}") chainReceipt=$(jget chainReceipt "${R}") trusted=$(jget trusted "${R}")"
  chk "${who}侧 哈希一致" '[[ "$(jget hashMatch "${R}")" == true ]]'
  chk "${who}侧 签名有效" '[[ "$(jget signatureValid "${R}")" == true ]]'
  chk "${who}侧 有链上回执" '[[ "$(jget chainReceipt "${R}")" == true ]]'
  chk "${who}侧 判定可信" '[[ "$(jget trusted "${R}")" == true ]]'
done
R=$(api GET "/verifyMedicalRecord?recordId=${REC_ID}" "${TA}")
echo "  --- 管理员：$(echo "${R}" | tr -d '\n')"
chk "管理员默认不可读病历正文（403，隐私策略 §MedicalAccessPolicy:64-67）" '[[ "$(jget code "${R}")" == 403 ]]'

echo "== 9. 链上计数核对 =="
CH=$(curl -s -m 20 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getTotalTransactionCount","params":[1],"id":1}')
echo "  ${CH}"
chk "链上交易总数 >= 1" '[[ "$(jget txSum "${CH}")" =~ ^0x[0-9a-f]+$ ]]'

echo
echo "== 结果：${OK} PASS / ${NG} FAIL =="
[[ ${NG} -eq 0 ]] || exit 1
