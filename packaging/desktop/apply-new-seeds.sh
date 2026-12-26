#!/usr/bin/env bash
# apply-new-seeds.sh — 把新加的两个种子（schema 漂移修正 + 演示账号）导入并复测登录
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
SEED="${PREFIX}/runtime/seed"
MY="${PREFIX}/runtime/mysql/mysql"; SOCK="${PREFIX}/data/run/mysqld.sock"
[[ -f "${PREFIX}/data/secrets/meditrust.env" ]] && . "${PREFIX}/data/secrets/meditrust.env"
run_sql() {
    local f="$1"
    [[ -f "$f" ]] || { echo "缺少 $f"; return 1; }
    echo "=== 导入 $(basename "$f") ==="
    "${MY}" --defaults-file="${PREFIX}/config/my.cnf" -S "${SOCK}" -uroot -p"${DB_PASSWORD:-}" \
        --default-character-set=utf8mb4 meditrust < "$f" 2>&1 | grep -v '^mysql: \[Warning\]'
}
run_sql "${SEED}/upgrade_t13_contract_registry.sql"
run_sql "${SEED}/upgrade_t14_record_pubkey_snapshot.sql"
run_sql "${SEED}/upgrade_t15_audit_actor_identity.sql"
run_sql "${SEED}/upgrade_t16_evidence_reconcile.sql"
run_sql "${SEED}/upgrade_t99_schema_drift.sql"
run_sql "${SEED}/upgrade_t98_demo_accounts.sql"
echo "=== 复查 ==="
"${MY}" --defaults-file="${PREFIX}/config/my.cnf" -S "${SOCK}" -uroot -p"${DB_PASSWORD:-}" meditrust -N -e \
  "SELECT user_id,user_name,adress,audit FROM sys_user; SELECT sys_user_id,medical_role,real_name FROM medical_user_profile; SELECT id,name,user_type FROM info" 2>&1 | grep -v '^mysql: \[Warning\]'
