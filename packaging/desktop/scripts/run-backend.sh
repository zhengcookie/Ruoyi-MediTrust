#!/usr/bin/env bash
# run-backend.sh — 由 meditrust-backend.service 调用
# 职责：选定端口 → 启动 java → **确认端口真的在监听** → 写 data/run/backend.port
#      → 前台等 java 退出（systemd 监管）
#
# 为什么不是"先写端口再 exec"：写端口与真正 bind 之间有一个空窗，抢不到端口时
# 启动器会读到一个假端口并去开浏览器，systemd 则按 Restart=on-failure 反复重启。
# 这里改成「监听成功才落盘 + 失败换端口重试」，把空窗关掉。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
set -a; source "${PREFIX}/config/meditrust.env"; set +a
set -a; source "${PREFIX}/data/secrets/meditrust.env"; set +a

mkdir -p "${RUN_DIR}" "${LOG_DIR}" "${UPLOAD_DIR}" "${PREFIX}/app/account"
PORT_FILE="${RUN_DIR}/backend.port"
rm -f "${PORT_FILE}"

JAVA_BIN="${PREFIX}/runtime/jre/bin/java"
JAVA_PID=""

cleanup() {
    rm -f "${PORT_FILE}"
    if [[ -n "${JAVA_PID}" ]] && kill -0 "${JAVA_PID}" 2>/dev/null; then
        kill -TERM "${JAVA_PID}" 2>/dev/null || true
    fi
}
# systemd stop 时 SIGTERM 打到本脚本，必须转发给 JVM，否则等 TimeoutStopSec 被 SIGKILL
on_term() { echo "[backend] 收到停止信号，转发给 JVM ..."; cleanup; exit 143; }
trap on_term TERM INT
trap 'rm -f "${PORT_FILE}"' EXIT

# 随机挑一个 20000-39999 的空闲端口（只在 BACKEND_PORT=0 时用）
pick_free_port() {
    local p
    for _ in $(seq 1 40); do
        p=$(( (RANDOM % 20000) + 20000 ))
        if ! ss -ltnH "sport = :${p}" 2>/dev/null | grep -q .; then
            echo "${p}"; return 0
        fi
    done
    return 1
}

port_listening() {
    ss -ltnH "sport = :$1" 2>/dev/null | grep -q .
}

# 热账户（#129）：只认显式配置的 MEDITRUST 加密 PEM（包外文件），不再按目录自动挑选任何 *_key_*.pem，
# 也绝不回退到 SDK 自生成的明文账号。口令只经环境变量 FISCO_ACCOUNT_PASSWORD 传给 Spring，
# 不出现在命令行参数/日志里；owner 私钥不进入运行时环境。
ACCOUNT_PEM="${FISCO_ACCOUNT_FILE_PATH:-${PREFIX}/app/account/hot-account.pem}"
if [[ ! -f "${ACCOUNT_PEM}" ]]; then
    echo "ERROR: 热账户加密 PEM 不存在：${ACCOUNT_PEM}" >&2
    echo "       请用 v2-ops generate-hot-account 生成，并设置 FISCO_ACCOUNT_FILE_PATH（见 docs/v2-governance-runbook.md）。" >&2
    exit 1
fi
if [[ -z "${FISCO_ACCOUNT_PASSWORD:-}" ]]; then
    echo "ERROR: 缺少环境变量 FISCO_ACCOUNT_PASSWORD（热账户 PEM 口令）；拒绝以空口令启动。" >&2
    exit 1
fi
if ! grep -q 'BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY' "${ACCOUNT_PEM}" 2>/dev/null; then
    echo "ERROR: ${ACCOUNT_PEM} 不是 MEDITRUST 加密 PEM（拒绝明文 PKCS8/SDK 账号私钥）。" >&2
    echo "       请用 v2-ops generate-hot-account 生成新的加密热账户文件。" >&2
    exit 1
fi
# 运行时环境硬拒绝 owner 私钥（合约管理员）：它只属于离线运维机，从配置文件/密钥库误带进来时宁可不启动。
if [[ -n "${FISCO_OWNER_PRIVATE_KEY:-}" ]]; then
    echo "ERROR: 运行时环境包含 FISCO_OWNER_PRIVATE_KEY（owner 私钥）；后端只允许受限的加密热账户，请从 ${PREFIX}/config 与 data/secrets 的运行时 env 中移除 owner 私钥后再启动。" >&2
    unset FISCO_OWNER_PRIVATE_KEY
    exit 1
fi
echo "[backend] 使用加密热账户 PEM ${ACCOUNT_PEM}（口令来自环境变量，不打印）"

EXTRA_ACCOUNT_ARGS=()
EXTRA_ACCOUNT_ARGS+=(--fisco.account.accountFilePath="${ACCOUNT_PEM}")

# 图形验证码走 java.awt；WSL/无 X11 环境必须显式 headless，
# 否则会去初始化 sun.awt.X11FontManager 并报 NoClassDefFoundError。
# log.path 是 logback.xml 里写死的 ${log.path}（默认 /home/ruoyi/logs），
# 只能靠系统属性覆盖，logging.file.path 对它无效。
JAVA_OPTS="${JAVA_OPTS:--Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dlog.path=${LOG_DIR}}"

start_java() {
    local port="$1"
    "${JAVA_BIN}" ${JAVA_OPTS} -jar "${PREFIX}/app/ruoyi-admin.jar" \
        --spring.config.additional-location="file:${PREFIX}/app/application-desktop.yml" \
        --server.port="${port}" \
        --server.address=127.0.0.1 \
        --spring.datasource.druid.master.url="jdbc:mysql://127.0.0.1:${MYSQL_PORT}/meditrust?useUnicode=true&characterEncoding=utf8&zeroDateTimeBehavior=convertToNull&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=GMT%2B8" \
        --spring.datasource.druid.master.username=root \
        --spring.datasource.druid.master.password="${DB_PASSWORD}" \
        --spring.redis.host=127.0.0.1 --spring.redis.port="${REDIS_PORT}" \
        --fisco.nodeList="${FISCO_NODE_LIST:-127.0.0.1:${FISCO_RPC_PORT}}" \
        --fisco.groupId="${FISCO_GROUP_ID:-1}" \
        --fisco.certPath="${FISCO_CERT_PATH:-${PREFIX}/app/conf}" \
        "${EXTRA_ACCOUNT_ARGS[@]}" \
        --ruoyi.profile="${UPLOAD_DIR}" \
        --logging.file.path="${LOG_DIR}" &
    JAVA_PID=$!
}

# 等端口真的监听；java 提前退出则立即返回失败（不必等到超时）
await_listen() {
    local port="$1" i
    for i in $(seq 1 150); do            # 150 × 0.2s = 30s 上限
        if port_listening "${port}"; then return 0; fi
        if ! kill -0 "${JAVA_PID}" 2>/dev/null; then return 1; fi
        sleep 0.2
    done
    return 1
}

PORT="${BACKEND_PORT:-0}"

if [[ "${PORT}" != "0" ]]; then
    # 固定端口：被占就明确失败，不自动换（与 check-port.sh 的约定一致）
    echo "[backend] 使用固定端口 ${PORT}"
    start_java "${PORT}"
    if ! await_listen "${PORT}"; then
        echo "ERROR: 后端未能在固定端口 ${PORT} 上监听（端口被占或启动失败）。" >&2
        echo "       查日志：${LOG_DIR}/ruoyi-admin.log；或把 config/meditrust.env 的 BACKEND_PORT 改回 0 用动态端口。" >&2
        wait "${JAVA_PID}" 2>/dev/null || true
        exit 1
    fi
    echo "${PORT}" > "${PORT_FILE}"
    echo "[backend] 已监听 ${PORT}（写入 ${PORT_FILE}）"
    rc=0; wait "${JAVA_PID}" || rc=$?; exit "${rc}"
fi

MAX_ATTEMPTS=5
for attempt in $(seq 1 "${MAX_ATTEMPTS}"); do
    PORT="$(pick_free_port)" || { echo "ERROR: 找不到空闲端口" >&2; exit 1; }
    echo "[backend] 第 ${attempt}/${MAX_ATTEMPTS} 次尝试端口 ${PORT}"
    start_java "${PORT}"
    if await_listen "${PORT}"; then
        echo "${PORT}" > "${PORT_FILE}"
        echo "[backend] 已监听 ${PORT}（写入 ${PORT_FILE}）"
        rc=0; wait "${JAVA_PID}" || rc=$?
        exit "${rc}"
    fi
    echo "[backend] 端口 ${PORT} 未能监听，换一个端口重试" >&2
    kill -TERM "${JAVA_PID}" 2>/dev/null || true
    wait "${JAVA_PID}" 2>/dev/null || true
    JAVA_PID=""
done

echo "ERROR: 连续 ${MAX_ATTEMPTS} 次都未能绑定端口，后端启动失败。" >&2
exit 1
