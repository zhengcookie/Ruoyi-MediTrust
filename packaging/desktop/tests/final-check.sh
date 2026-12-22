#!/usr/bin/env bash
# final-check.sh — 发布前的「全新安装」总验收（测试资产，不进发行包）
#
# 用法（在 WSL 里跑，root）：
#   bash /mnt/d/.../packaging/desktop/tests/final-check.sh [发行包目录]
#
# 做四件事：
#   1. 用发行包内容覆盖 /opt/meditrust 的 scripts/seed/config/systemd（模拟一次全新安装）
#   2. 清空 data/（保留 secrets，模拟真实升级/重装语义）
#   3. provision → install-units → start-all → verify-e2e
#   4. stop-all 后要求四个单元全部 inactive（不是 failed）
set -uo pipefail
P="${MEDITRUST_PREFIX:-/opt/meditrust}"
PKG="${1:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust}"
FAIL=0
ok()   { echo "  [ok]   $*"; }
bad()  { echo "  [FAIL] $*"; FAIL=$((FAIL+1)); }

echo "==== 0. 准备（用发行包覆盖运行时脚本与种子） ===="
bash "${P}/scripts/stop-all.sh" >/dev/null 2>&1 || true
cp -f "${PKG}/scripts/"*.sh "${P}/scripts/" 2>/dev/null
cp -f "${PKG}/scripts/lib/"*.sh "${P}/scripts/lib/" 2>/dev/null
cp -f "${PKG}/runtime/seed/"*.sql "${P}/runtime/seed/" 2>/dev/null
cp -f "${PKG}/config/"* "${P}/config/" 2>/dev/null
cp -f "${PKG}/systemd/"*.service "${P}/systemd/" 2>/dev/null
cp -f "${PKG}/systemd/"*.target "${P}/systemd/" 2>/dev/null
chmod 755 "${P}/scripts/"*.sh "${P}/scripts/lib/"*.sh 2>/dev/null
ok "已同步发行包内容"

# 可选的端口覆盖：开发机上 13306 常被别的 MySQL 占着，跑验收时临时换一个端口，
# 验证的正是"端口可配置"这条设计，而不是去动别人的数据库。
if [[ -n "${MEDITRUST_TEST_MYSQL_PORT:-}" ]]; then
    sed -i "s/^MYSQL_PORT=.*/MYSQL_PORT=${MEDITRUST_TEST_MYSQL_PORT}/" "${P}/config/meditrust.env"
    ok "MySQL 端口覆盖为 ${MEDITRUST_TEST_MYSQL_PORT}"
fi

echo "==== 1. 清空数据目录（保留 secrets） ===="
rm -rf "${P}/data/mysql" "${P}/data/fisco" "${P}/data/redis" \
       "${P}/data/run" "${P}/data/logs" "${P}/data/uploads" "${P}/data/.seeded"
ok "data/ 已清空"

echo "==== 2. provision ===="
if bash "${P}/scripts/provision.sh" >/tmp/provision.log 2>&1; then ok "provision 成功"
else bad "provision 失败："; tail -20 /tmp/provision.log | sed 's/^/    /'; fi

echo "==== 3. install-units + start-all ===="
bash "${P}/scripts/install-units.sh" >/tmp/units.log 2>&1 || { bad "install-units 失败"; tail -10 /tmp/units.log | sed 's/^/    /'; }
if bash "${P}/scripts/start-all.sh" >/tmp/start.log 2>&1; then ok "start-all 成功：$(grep -o 'http://[^ ]*' /tmp/start.log | tail -1)"
else bad "start-all 失败："; tail -20 /tmp/start.log | sed 's/^/    /'; fi

echo "==== 4. verify-e2e ===="
OUT="$(bash "${P}/scripts/verify-e2e.sh" 2>&1)"; VRC=$?
echo "${OUT}" | grep -E '^====|^  ' | sed 's/^/  /'
[[ ${VRC} -eq 0 ]] && ok "verify-e2e 退出码 0" || bad "verify-e2e 退出码 ${VRC}（断言失败）"
grep -q '"code":200,"msg":"登录成功"' <<<"${OUT}" && ok "登录成功" || bad "登录未成功"
grep -q '"blockNumber"' <<<"${OUT}"               && ok "链 JSON-RPC 有响应" || bad "链 JSON-RPC 无响应"
grep -q '云链·医问' <<<"${OUT}"                   && ok "前端标题正确" || bad "前端标题异常"
for u in doctor01 patient01; do
  grep -q "${u}" <<<"${OUT}" && ok "演示账号 ${u} 存在" || bad "演示账号 ${u} 缺失"
done

echo "==== 5. 停止并检查单元状态 ===="
bash "${P}/scripts/stop-all.sh" >/dev/null 2>&1
sleep 2
ST="$(systemctl is-active meditrust-mysql meditrust-redis meditrust-fisco meditrust-backend | tr '\n' ' ')"
echo "  ${ST}"
[[ "${ST}" == "inactive inactive inactive inactive " ]] && ok "四个单元全部干净停止" || bad "停止后状态异常：${ST}"

echo
if [[ ${FAIL} -eq 0 ]]; then echo "==== 全部通过 ===="; else echo "==== 失败 ${FAIL} 项 ===="; fi
exit $(( FAIL > 0 ))
