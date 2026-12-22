#!/usr/bin/env bash
# fix-db-account.sh — 给已初始化好的库补 'root'@'127.0.0.1' 账号
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
set -a; source "${PREFIX}/config/meditrust.env"; set +a
set -a; source "${PREFIX}/data/secrets/meditrust.env"; set +a
MYSQL="${PREFIX}/runtime/mysql/mysql"
SOCKET="${PREFIX}/data/run/mysqld.sock"

"${MYSQL}" --socket="${SOCKET}" -u root -p"${DB_PASSWORD}" <<SQL
CREATE USER IF NOT EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '${DB_PASSWORD}';
ALTER USER 'root'@'127.0.0.1' IDENTIFIED BY '${DB_PASSWORD}';
GRANT ALL PRIVILEGES ON *.* TO 'root'@'127.0.0.1' WITH GRANT OPTION;
FLUSH PRIVILEGES;
SELECT user, host FROM mysql.user WHERE user='root';
SQL
echo "[db] 账号已修复"
