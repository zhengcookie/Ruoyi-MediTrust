#!/usr/bin/env bash
# stop-instance.sh — 先停 manager（否则它会把刚停掉的服务又拉起来），再停 target
set -uo pipefail
P="${MEDITRUST_PREFIX:-/opt/meditrust}"
PIDFILE="${P}/data/run/manager.pid"
if [[ -f "$PIDFILE" ]]; then
    MPID="$(cat "$PIDFILE" 2>/dev/null || true)"
    if [[ -n "${MPID:-}" ]] && kill -0 "$MPID" 2>/dev/null; then
        echo "[stop-instance] 停 manager (pid $MPID)"
        kill -TERM "$MPID" 2>/dev/null || true
        for _ in $(seq 1 120); do
            kill -0 "$MPID" 2>/dev/null || break
            sleep 1
        done
        kill -0 "$MPID" 2>/dev/null && { echo "[stop-instance] manager 未退出，SIGKILL"; kill -9 "$MPID" 2>/dev/null || true; }
    else
        echo "[stop-instance] manager 未运行"
    fi
else
    echo "[stop-instance] 无 manager.pid"
fi
systemctl stop meditrust.target 2>/dev/null || true
sleep 3
echo "[stop-instance] 单元状态：$(systemctl is-active meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend | tr '\n' ' ')"
echo "[stop-instance] 13306：$(ss -ltnH 'sport = :13306' | wc -l) 个监听"
