#!/usr/bin/env bash
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
MY="${PREFIX}/runtime/mysql/mysql"; SOCK="${PREFIX}/data/run/mysqld.sock"
[[ -f "${PREFIX}/data/secrets/meditrust.env" ]] && . "${PREFIX}/data/secrets/meditrust.env"
q() { "${MY}" --defaults-file="${PREFIX}/config/my.cnf" -S "${SOCK}" -uroot -p"${DB_PASSWORD:-}" meditrust -N -e "$1" 2>&1 | grep -v '^mysql: \[Warning\]'; }
echo "=== 关键表行数 ==="
q "SELECT 'info',COUNT(*) FROM info UNION ALL SELECT 'medical_user_profile',COUNT(*) FROM medical_user_profile UNION ALL SELECT 'med_diagnosis',COUNT(*) FROM med_diagnosis UNION ALL SELECT 'audit_log',COUNT(*) FROM audit_log UNION ALL SELECT 'appointments',COUNT(*) FROM appointments UNION ALL SELECT 'medical_record',COUNT(*) FROM medical_record"
echo "=== info 表结构 ==="
q "SHOW COLUMNS FROM info"
echo "=== info 现有账号 ==="
q "SELECT id,name,user_type,LEFT(password,12),email FROM info LIMIT 10"
echo "=== medical_user_profile 结构 ==="
q "SHOW COLUMNS FROM medical_user_profile"
