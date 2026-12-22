#!/usr/bin/env bash
# manager.sh — WSL 前台常驻管理进程（由 Windows 启动器在 WSL 中启动并保持运行）
# 作用：① 让 WSL 实例在服务运行期间保持存活；
#      ② 服务掉了尝试恢复，但**有上限**——救不回来就带着原因退出，不无限重启；
#      ③ 收到 SIGTERM 时按序停止。
#
# 为什么要上限：早先的版本对每个非 active 单元每 5 秒无条件 systemctl start，
# 一个持续崩溃的 backend 会变成永不停止的重启风暴，把真正的报错刷出 journal 之外，
# 现场看到的现象是"服务一直在转圈但网页打不开"。
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
set -a; source "${PREFIX}/config/meditrust.env"; set +a

RUN_DIR="${PREFIX}/data/run"
mkdir -p "${RUN_DIR}"
echo "$$" > "${RUN_DIR}/manager.pid"

MAX_ATTEMPTS="${MANAGER_MAX_ATTEMPTS:-3}"   # 每个单元连续失败多少次后放弃
BACKOFF_START=5
BACKOFF_MAX=60
backoff="${BACKOFF_START}"

UNITS=(meditrust-mysql.service meditrust-redis.service meditrust-fisco.service meditrust-backend.service)
declare -A fails=()

stop_requested=0
on_term() {
    stop_requested=1
    echo "[manager] 收到停止信号，按序停止服务 ..."
    "${PREFIX}/scripts/stop-all.sh" || true
    rm -f "${RUN_DIR}/manager.pid"
    exit 0
}
trap on_term TERM INT

echo "[manager] 前台常驻，监控 meditrust.target（单单元最多恢复 ${MAX_ATTEMPTS} 次）"

while [[ ${stop_requested} -eq 0 ]]; do
    # target 整体不是 active，说明有人显式 stop 过或启动阶段就失败了：
    # 这时再去 start 单个单元只会和 stop 打架，直接收摊
    if ! systemctl is-active --quiet meditrust.target; then
        echo "[manager] meditrust.target 不在 active（被整体停止或启动失败），停止监控"
        rm -f "${RUN_DIR}/manager.pid"
        exit 1
    fi

    unhealthy=0
    for unit in "${UNITS[@]}"; do
        if systemctl is-active --quiet "${unit}"; then
            fails["${unit}"]=0
            continue
        fi

        unhealthy=1
        n=$(( ${fails["${unit}"]:-0} + 1 ))
        fails["${unit}"]=${n}
        echo "[manager] ${unit} 不在运行（第 ${n}/${MAX_ATTEMPTS} 次），尝试恢复 ..."
        systemctl start "${unit}" >/dev/null 2>&1 || true

        if (( n >= MAX_ATTEMPTS )); then
            echo "[manager] ${unit} 连续 ${n} 次都没恢复，放弃自动重启。最近日志："
            systemctl --no-pager -l status "${unit}" 2>&1 | tail -n 12 | sed 's/^/[manager]   /'
            echo "[manager] 请检查 ${PREFIX}/data/logs 下的日志后重新启动 MediTrust。"
            rm -f "${RUN_DIR}/manager.pid"
            exit 1
        fi
    done

    if (( unhealthy )); then
        # 退避：5 → 10 → 20 → 40 → 60 秒封顶，避免把 journal 刷爆
        sleep "${backoff}" &
        wait $! 2>/dev/null || true
        backoff=$(( backoff * 2 > BACKOFF_MAX ? BACKOFF_MAX : backoff * 2 ))
    else
        backoff="${BACKOFF_START}"
        sleep "${BACKOFF_START}" &
        wait $! 2>/dev/null || true
    fi
done
