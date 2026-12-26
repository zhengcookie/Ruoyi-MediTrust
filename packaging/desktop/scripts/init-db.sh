#!/usr/bin/env bash
# init-db.sh — 首次初始化 MySQL 数据目录并导入种子（幂等：已初始化则跳过）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
set -a; source "${PREFIX}/config/meditrust.env"; set +a
set -a; source "${PREFIX}/data/secrets/meditrust.env"; set +a

DATA_MYSQL="${PREFIX}/data/mysql"
# my.cnf 必须放在 datadir 之外：mysqld --initialize 要求 datadir 为空，
# 配置文件放进去会被当成"目录里已有文件"而直接中止。
MYCNF="${PREFIX}/config/my.cnf"
SOCKET="${PREFIX}/data/run/mysqld.sock"
SEED_DIR="${PREFIX}/runtime/seed"
MYSQLD="${PREFIX}/runtime/mysql/mysqld"
MYSQL="${PREFIX}/runtime/mysql/mysql"

[[ -x "$MYSQLD" ]] || { echo "缺少 mysqld: $MYSQLD" >&2; exit 1; }
# secure-file-priv 指向 data/uploads：mysqld 启动时会对该路径做 realpath()，
# 目录不存在会直接报 "Error on realpath() ... (Error 2 - No such file or directory)" 并退出，
# 所以这里必须把运行期目录一次建全（不能等 provision 第 3 步才建）。
mkdir -p "$DATA_MYSQL" "${PREFIX}/data/run" "${PREFIX}/data/logs" \
         "${PREFIX}/data/uploads" "${PREFIX}/data/redis"

# 生成 my.cnf 的三种情况：文件不存在、内容是未渲染的模板（含 @PREFIX@）、
# 或权限过于宽松（从 Windows 拷来的文件是 777，MySQL 会直接忽略该配置文件，
# 然后回落到 basedir=/opt/meditrust/runtime，报 "Can't find error-message file"）。
# 因此这里不沿用模板，而是每次按实际 PREFIX 重写并以 600 落盘。
need_cnf=1
if [[ -f "$MYCNF" ]] && ! grep -q '@PREFIX@' "$MYCNF" 2>/dev/null; then
    perm=$(stat -c '%a' "$MYCNF")
    [[ "$perm" == "600" || "$perm" == "640" || "$perm" == "644" ]] && need_cnf=0
fi
if [[ "$need_cnf" == "1" ]]; then
    prev_umask=$(umask); umask 077
    cat > "$MYCNF" <<EOF
[mysqld]
# rootfs 以 root 运行，mysqld 默认拒绝以 root 启动，必须显式声明。
user=root
basedir=${PREFIX}/runtime/mysql
lc-messages-dir=${PREFIX}/runtime/mysql/share/mysql
datadir=${DATA_MYSQL}
port=${MYSQL_PORT}
socket=${SOCKET}
pid-file=${PREFIX}/data/run/mysqld.pid
log-error=${PREFIX}/data/logs/mysqld.err
bind-address=127.0.0.1
skip-name-resolve
character-set-server=utf8mb4
collation-server=utf8mb4_general_ci
default-time-zone='+08:00'
max_connections=200
mysqlx=OFF
plugin_dir=${PREFIX}/runtime/mysql/plugin
secure-file-priv=${PREFIX}/data/uploads
EOF
    umask "$prev_umask"
    chmod 600 "$MYCNF"
    echo "[db] 已写 my.cnf（权限 600）"
fi

if [[ ! -d "${DATA_MYSQL}/mysql" ]]; then
    echo "[db] 初始化数据目录（root 空密码，随后立即设置密码）..."
    "$MYSQLD" --defaults-file="$MYCNF" --initialize-insecure
else
    echo "[db] 数据目录已初始化，跳过"
fi

echo "[db] 临时启动 mysqld 完成账号与种子初始化 ..."
# 固定端口被占时 mysqld 会直接 Aborting，留下来的是「60s 未就绪」这种看不出原因的错误。
# 这里先查一次端口，把真正的原因（谁占着 13306）打出来，而不是等 60 秒超时。
if ! bash "${HERE}/lib/check-port.sh" "${MYSQL_PORT:-13306}" mysql; then
    echo "[db] 提示：另一个 MediTrust 实例（或开发机的 MySQL）正在使用该端口。" >&2
    echo "     请先停掉它：wsl -d <发行版名> -u root -- systemctl stop meditrust.target" >&2
    exit 1
fi
"$MYSQLD" --defaults-file="$MYCNF" &
TMP_PID=$!
cleanup() { kill "$TMP_PID" 2>/dev/null || true; wait "$TMP_PID" 2>/dev/null || true; }
trap cleanup EXIT

for _ in $(seq 1 60); do
    [[ -S "$SOCKET" ]] && break
    # mysqld 已经退出就别再傻等满 60 秒
    kill -0 "$TMP_PID" 2>/dev/null || break
    sleep 1
done
[[ -S "$SOCKET" ]] || {
    echo "mysqld 未能就绪（进程已退出或超时）。最近日志：" >&2
    tail -n 15 "${PREFIX}/data/logs/mysqld.err" 2>/dev/null | sed 's/^/       /' >&2
    exit 1
}

if [[ ! -d "${DATA_MYSQL}/meditrust" ]]; then
    echo "[db] 创建库 meditrust 并设置 root 密码 ..."
    "$MYSQL" --socket="$SOCKET" -u root <<SQL
CREATE DATABASE IF NOT EXISTS meditrust DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
ALTER USER 'root'@'localhost' IDENTIFIED BY '${DB_PASSWORD}';
-- my.cnf 开了 skip-name-resolve，127.0.0.1 不会被解析成 localhost，
-- 因此必须显式建 'root'@'127.0.0.1'，否则 JDBC 走 TCP 会报
-- "Host '127.0.0.1' is not allowed to connect to this MySQL server"。
CREATE USER IF NOT EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '${DB_PASSWORD}';
ALTER USER 'root'@'127.0.0.1' IDENTIFIED BY '${DB_PASSWORD}';
GRANT ALL PRIVILEGES ON *.* TO 'root'@'127.0.0.1' WITH GRANT OPTION;
FLUSH PRIVILEGES;
SQL
else
    echo "[db] 库已存在，跳过建库"
fi

if [[ ! -f "${PREFIX}/data/.seeded" ]]; then
    echo "[db] 导入种子（按依赖顺序）..."
    # 顺序说明：
    #   upgrade_t0_legacy_schema.sql 由 make-seed.sh 从最新备份导出中抽取
    #     旧版业务表 DDL（appointments/info/medical_record/medical_records/users），
    #     供 t2 做 ALTER 迁移。直接导入整份备份或 meditrust-chain.sql 都会
    #     DROP 掉 sys_*/qrtz_*，让 ry/quartz 撞上重复定义。
    #   ry_20231130.sql / quartz.sql 随后建立 RuoYi 与 Quartz 表。
    #   upgrade_t1..t10 再把业务表演进到单数权威模型。
    # t99 必须排在 t98 之前：t99 补 sys_user.adress / audit 两列（SysUserMapper.xml
    # 明确 select 这两列，缺列会让整条认证链 500），而 t98 的演示账号 INSERT 用到了它们。
    # t98 建 doctor01（医生）/ patient01（患者）与 medical_user_profile 三条医疗身份：
    # 医疗登录是「sys_user 认证 → medical_user_profile 取医疗身份」，profile 为空时
    # 即使密码正确也会被拒，所以空库必须带上 t98。
    for f in upgrade_t0_legacy_schema.sql ry_20231130.sql quartz.sql \
             upgrade_t1_identity.sql upgrade_t2_medical_model.sql upgrade_t3_record_evidence.sql \
             upgrade_t4_admin_menu.sql upgrade_t5_diagnosis_v2.sql upgrade_t8_audit_log.sql \
             upgrade_t10_identity_seam.sql upgrade_t11_authorization_identity.sql \
             upgrade_t12_register_login_email.sql upgrade_t13_contract_registry.sql \
             upgrade_t14_record_pubkey_snapshot.sql upgrade_t15_audit_actor_identity.sql \
             upgrade_t16_evidence_reconcile.sql \
             upgrade_t99_schema_drift.sql upgrade_t98_demo_accounts.sql; do
        if [[ -f "${SEED_DIR}/${f}" ]]; then
            echo "   -> ${f}"
            "$MYSQL" --socket="$SOCKET" -u root -p"${DB_PASSWORD}" meditrust < "${SEED_DIR}/${f}"
        else
            echo "   !! 缺少种子 ${SEED_DIR}/${f}" >&2
        fi
    done
    touch "${PREFIX}/data/.seeded"
else
    echo "[db] 种子已导入过，跳过"
fi

echo "[db] 停止临时 mysqld ..."
cleanup
trap - EXIT
echo "[db] 完成"
