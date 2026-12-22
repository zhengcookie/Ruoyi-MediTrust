#!/usr/bin/env bash
# accept-10.5.sh — 按方案 §10.5 逐条验收第一阶段最小闭环
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
export no_proxy="127.0.0.1,localhost"; export NO_PROXY="${no_proxy}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY
PORT="$(cat "${PREFIX}/data/run/backend.port" 2>/dev/null || echo "")"
BASE="http://127.0.0.1:${PORT}"
PASS=0; FAIL=0
ok()   { echo "  [PASS] $1"; PASS=$((PASS+1)); }
bad()  { echo "  [FAIL] $1  -> $2"; FAIL=$((FAIL+1)); }

echo "== 1. 四个服务由 systemd 管理 =="
for u in mysql redis fisco backend; do
    s="$(systemctl is-active "meditrust-${u}.service" 2>/dev/null)"
    [[ "${s}" == "active" ]] && ok "meditrust-${u} active" || bad "meditrust-${u}" "${s}"
done

echo "== 2. 端口只监听回环，且是规划端口 =="
LISTEN="$(ss -ltnH 2>/dev/null)"
for spec in "13306:mysql" "16379:redis" "20200:fisco-channel" "8545:fisco-jsonrpc" "${PORT}:backend"; do
    p="${spec%%:*}"; n="${spec##*:}"
    if echo "${LISTEN}" | grep -qE "(127\.0\.0\.1|\[::ffff:127\.0\.0\.1\]|\[::1\]):${p}\b"; then
        ok "${n} 监听 ${p}（回环）"
    else
        bad "${n} 监听 ${p}" "未发现回环监听"
    fi
done
if echo "${LISTEN}" | grep -qE '0\.0\.0\.0:(13306|16379|20200|8545)'; then bad "存在 0.0.0.0 监听" "见 ss 输出"; else ok "无 0.0.0.0 暴露"; fi

echo "== 3. 前端静态资源 =="
code="$(curl -s -o /tmp/idx.html -w '%{http_code}' -m 6 "${BASE}/index.html")"
[[ "${code}" == "200" ]] && grep -q '<div id="app">' /tmp/idx.html && ok "index.html 200 且是 SPA 外壳" || bad "index.html" "${code}"
asset="$(grep -o '/assets/[^"]*\.js' /tmp/idx.html | head -1)"
code="$(curl -s -o /dev/null -w '%{http_code}' -m 6 "${BASE}${asset}")"
[[ "${code}" == "200" ]] && ok "入口 JS ${asset} 200" || bad "入口 JS" "${code}"

echo "== 4. 图形验证码 =="
code="$(curl -s -o /tmp/cap.json -w '%{http_code}' -m 6 "${BASE}/captchaImage")"
UUID="$(sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p' /tmp/cap.json)"
[[ "${code}" == "200" && -n "${UUID}" ]] && ok "captchaImage 200，返回 uuid" || bad "captchaImage" "${code}"

echo "== 5. 医疗登录（admin / userType=3） =="
CODE="$("${PREFIX}/runtime/redis/redis-cli" -p 16379 get "captcha_codes:${UUID}" 2>/dev/null | tr -d '"')"
RESP="$(curl -s -m 10 -X POST "${BASE}/login" -d "userName=admin&password=admin123&userType=3&code=${CODE}&uuid=${UUID}")"
TOKEN="$(echo "${RESP}" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')"
[[ -n "${TOKEN}" ]] && ok "登录成功，拿到 token" || bad "登录" "${RESP:0:160}"

echo "== 6. 带 token 的鉴权接口 =="
if [[ -n "${TOKEN}" ]]; then
    for ep in "/getInfo" "/getMedicalRecordList" "/getPatientsList"; do
        body="$(curl -s -m 8 "${BASE}${ep}" -H "Authorization: Bearer ${TOKEN}")"
        if echo "${body}" | grep -qiE '"code":(401|403)|认证失败'; then
            bad "${ep}" "${body:0:120}"
        else
            ok "${ep} 返回业务数据"
        fi
    done
else
    bad "鉴权接口" "无 token，跳过"
fi

echo "== 7. 动态端口状态文件 =="
[[ -f "${PREFIX}/data/run/backend.port" ]] && [[ -n "${PORT}" ]] && ok "backend.port = ${PORT}" || bad "backend.port" "缺失"

echo
echo "==== 结果：PASS=${PASS} FAIL=${FAIL} ===="
