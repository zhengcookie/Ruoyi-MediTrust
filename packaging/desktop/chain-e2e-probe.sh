#!/usr/bin/env bash
# chain-e2e-probe.sh — 验证「链上真的有数据」以及后端读链接口可用。
# 不做写操作（写病历会改业务库状态），只读：块高、交易数、合约里的用户表、链上用户列表接口。
set -uo pipefail
P=/opt/meditrust
PORT=$(cat "$P/data/run/backend.port")
BASE="http://127.0.0.1:${PORT}"

rpc() {
  curl -s -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
    -d "{\"jsonrpc\":\"2.0\",\"method\":\"$1\",\"params\":$2,\"id\":1}"
}
echo "=== 块高 ==="
rpc getBlockNumber '[1]'; echo
echo "=== 交易统计 ==="
rpc getTotalTransactionCount '[1]'; echo

TOKEN=$(curl -s "$BASE/captchaImage" >/dev/null; \
  UUID=$(curl -s "$BASE/captchaImage" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p'); \
  CODE=$("${P}/runtime/redis/redis-cli" -p 16379 --no-auth-warning GET "captcha_codes:${UUID}" | tr -d '"'); \
  curl -s -X POST "$BASE/login" -d "userName=doctor01&password=admin123&userType=2&code=${CODE}&uuid=${UUID}" |
    sed -n 's/.*"token":"\([^"]*\)".*/\1/p')

echo "=== 医生 token 长度 ${#TOKEN} ==="
for ep in /getAllDoctorsName /getAllPatientssName /getAppointmentsList /getMedicalRecordList; do
  printf '%-26s ' "${ep}"
  curl -s -m 15 -H "Authorization: Bearer ${TOKEN}" "${BASE}${ep}" | head -c 300; echo
done
