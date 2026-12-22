#!/usr/bin/env bash
# healthcheck.sh — 校验四个服务与后端 HTTP 就绪；输出实际访问地址
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
set -a; source "${PREFIX}/config/meditrust.env"; set +a

fail=0
check_unit() {
    local unit="$1"
    if systemctl is-active --quiet "${unit}"; then
        echo "  [ok]   ${unit} active"
    else
        echo "  [FAIL] ${unit} 未运行（systemctl status ${unit}）" >&2
        fail=1
    fi
}
check_unit meditrust-mysql.service
check_unit meditrust-redis.service
check_unit meditrust-fisco.service
check_unit meditrust-backend.service

# 端口就绪（等待后端完成启动）
if [[ ${fail} -eq 0 ]]; then
    "${PREFIX}/scripts/lib/wait-for.sh" 127.0.0.1 "${MYSQL_PORT}" 30 mysql || fail=1
    "${PREFIX}/scripts/lib/wait-for.sh" 127.0.0.1 "${REDIS_PORT}" 30 redis || fail=1
    "${PREFIX}/scripts/lib/wait-for.sh" 127.0.0.1 "${FISCO_RPC_PORT}" 60 fisco || fail=1

    PORT_FILE="${PREFIX}/data/run/backend.port"
    for ((i=0; i<90; i++)); do
        [[ -s "${PORT_FILE}" ]] && break
        sleep 1
    done
    PORT="$(cat "${PORT_FILE}" 2>/dev/null || echo "")"
    if [[ -z "${PORT}" ]]; then
        echo "  [FAIL] 后端端口文件未生成：${PORT_FILE}" >&2
        fail=1
    else
        # 端口文件在 Spring Boot 启动早期就写好了，此时 Tomcat 还没 bind 端口，
        # 只 curl 一次必然误报失败。这里按 1s 间隔轮询，最多等 120s。
        # 注意 --noproxy：WSL 里常常带着 http_proxy（如 127.0.0.1:7897），
        # 不加这个参数时对 127.0.0.1 的请求也会被代理接管，返回 502，
        # 表现为「后端明明起来了，健康检查却永远失败」。
        http_ok=0
        for ((i=0; i<120; i++)); do
            if curl -fsS --noproxy '*' -m 3 "http://127.0.0.1:${PORT}/" -o /dev/null 2>/dev/null; then
                http_ok=1; break
            fi
            systemctl is-active --quiet meditrust-backend.service || break
            sleep 1
        done
        if [[ ${http_ok} -eq 1 ]]; then
            echo "  [ok]   后端 HTTP 就绪 http://127.0.0.1:${PORT}/"
        else
            echo "  [FAIL] 后端 HTTP 未响应 http://127.0.0.1:${PORT}/（已等待 ${i}s）" >&2
            fail=1
        fi
    fi
fi

if [[ ${fail} -ne 0 ]]; then
    echo "健康检查未通过。最近日志：" >&2
    journalctl -u 'meditrust-*' -n 20 --no-pager 2>/dev/null >&2 || true
    exit 1
fi
echo "[meditrust] 健康检查通过。"
