#!/usr/bin/env bash
# wait-for.sh <host> <port> <timeout-seconds> <name>
set -uo pipefail
host="${1:?host}"; port="${2:?port}"; timeout="${3:-60}"; name="${4:-service}"
for ((i=0; i<timeout; i++)); do
    if (exec 3<>"/dev/tcp/${host}/${port}") 2>/dev/null; then exec 3>&- 2>/dev/null || true; exit 0; fi
    sleep 1
done
echo "ERROR: ${name} 在 ${timeout}s 内未就绪（${host}:${port}）。请查看 data/logs/ 与 journalctl -u meditrust-*.service。" >&2
exit 1
