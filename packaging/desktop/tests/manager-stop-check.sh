#!/usr/bin/env bash
# manager-stop-check.sh — 验证「按序停止」所依赖的机制：
#   起 target → 拉起 manager → 给 manager 发 SIGTERM → 它应自己执行 stop-all 并退出
#   然后四个单元必须全部 inactive、端口全部释放。
# 这正是 Windows 启动器 StopAll() 依赖的行为（它不是直接 kill wsl.exe）。
set -uo pipefail
P="${MEDITRUST_PREFIX:-/opt/meditrust}"
PIDFILE="${P}/data/run/manager.pid"
FAIL=0
ok()  { echo "  [ok]   $*"; }
bad() { echo "  [FAIL] $*"; FAIL=$((FAIL+1)); }

echo "==== 1. 起服务 ===="
bash "${P}/scripts/start-all.sh" >/tmp/ms-start.log 2>&1 && ok "start-all 通过" || { bad "start-all 失败"; tail -12 /tmp/ms-start.log; }

echo "==== 2. 拉起 manager ===="
rm -f "$PIDFILE"
setsid "${P}/scripts/manager.sh" >/tmp/ms-manager.log 2>&1 &
for _ in $(seq 1 20); do [[ -f "$PIDFILE" ]] && break; sleep 0.5; done
[[ -f "$PIDFILE" ]] && ok "manager 已写 pid 文件：$(cat "$PIDFILE")" || bad "manager 未写 pid 文件"

echo "==== 3. 发 SIGTERM（模拟启动器 StopAll 的第一步）===="
MPID="$(cat "$PIDFILE" 2>/dev/null || echo)"
if [[ -n "${MPID:-}" ]] && kill -0 "$MPID" 2>/dev/null; then
    kill -TERM "$MPID"
else
    bad "manager 进程不存在，无法测试"; exit 1
fi
for _ in $(seq 1 120); do kill -0 "$MPID" 2>/dev/null || break; sleep 1; done
kill -0 "$MPID" 2>/dev/null && bad "manager 60s 内未退出" || ok "manager 已自行退出"

echo "==== 4. 单元与端口 ===="
sleep 2
ST="$(systemctl is-active meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend | tr '\n' ' ')"
echo "  ${ST}"
[[ "${ST}" == "inactive inactive inactive inactive " ]] && ok "四个单元全部干净停止" || bad "停止后状态异常：${ST}"
for p in 13306 16379 20200 30300 8545; do
    n="$(ss -ltnH "sport = :$p" 2>/dev/null | wc -l)"
    [[ "$n" == "0" ]] && ok "端口 ${p} 已释放" || bad "端口 ${p} 仍被占用"
done

echo
[[ ${FAIL} -eq 0 ]] && echo "==== manager 按序停止：通过 ====" || echo "==== 失败 ${FAIL} 项 ===="
exit $(( FAIL > 0 ))
