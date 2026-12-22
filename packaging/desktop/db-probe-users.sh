#!/usr/bin/env bash
# db-probe-users.sh — 看种子库里的账号情况，定位登录失败原因
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
MY="${PREFIX}/runtime/mysql/mysql"
SOCK="${PREFIX}/data/run/mysqld.sock"
# root 密码由 gen-secrets.sh 生成，落在 data/secrets/meditrust.env 的 DB_PASSWORD。
[[ -f "${PREFIX}/data/secrets/meditrust.env" ]] && . "${PREFIX}/data/secrets/meditrust.env"
q() { "${MY}" --defaults-file="${PREFIX}/config/my.cnf" -S "${SOCK}" -uroot -p"${DB_PASSWORD:-}" meditrust -N -e "$1" 2>&1 | grep -v '^mysql: \[Warning\]'; }

echo "=== sys_user 前 10 ==="
q "SELECT user_id,user_name,nick_name,status,del_flag,LEFT(password,12) FROM sys_user ORDER BY user_id LIMIT 10"
echo "=== 各表行数 ==="
q "SELECT 'sys_user',COUNT(*) FROM sys_user UNION ALL SELECT 'users',COUNT(*) FROM users UNION ALL SELECT 'sys_role',COUNT(*) FROM sys_role UNION ALL SELECT 'sys_user_role',COUNT(*) FROM sys_user_role"
echo "=== admin 的密码哈希全文 ==="
q "SELECT user_name, password FROM sys_user WHERE user_name='admin'"
echo "=== users 表结构 ==="
q "SHOW COLUMNS FROM users" | head -20
