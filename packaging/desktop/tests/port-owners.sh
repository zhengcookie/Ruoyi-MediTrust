#!/usr/bin/env bash
# port-owners.sh — 打印若干端口上的监听者（跨发行版定位用）
set -uo pipefail
for p in 13306 16379 20200 30300 8545; do
    echo "--- :$p ---"
    ss -ltnp "sport = :$p" 2>/dev/null | tail -n +2
done
echo "=== 相关进程 ==="
for d in /proc/[0-9]*; do
    pid=${d#/proc/}
    exe=$(readlink -f "$d/exe" 2>/dev/null || true)
    case "$exe" in
        *mysqld|*redis-server|*fisco-bcos) echo "pid=$pid exe=$exe" ;;
    esac
done
echo "=== 本发行版 hostname/netns ==="
echo "hostname=$(hostname) netns=$(readlink /proc/self/ns/net)"
