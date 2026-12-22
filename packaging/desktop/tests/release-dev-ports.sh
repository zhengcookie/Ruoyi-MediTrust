#!/usr/bin/env bash
# release-dev-ports.sh — 释放开发机 Ubuntu 发行版里占用桌面包默认端口的旧服务
# 背景：WSL 使用 networkingMode=mirrored，所有发行版共用同一网络命名空间，
#      旧开发栈（system mysql 13306、redis 16379、demo 链 20200/30300/8545）
#      会和桌面包抢同一批固定端口。
set -uo pipefail
echo "=== 停止 system mysql / redis-server ==="
systemctl stop mysql 2>&1 || true
systemctl stop redis-server 2>&1 || true
echo "=== 停止旧 demo 链 ==="
pkill -f 'meditrust-demo-chain' 2>/dev/null || true
sleep 2
for p in 13306 16379 20200 30300 8545 8555; do
    n="$(ss -ltnH "sport = :$p" 2>/dev/null | wc -l)"
    echo "  $p: ${n} 个监听"
done
