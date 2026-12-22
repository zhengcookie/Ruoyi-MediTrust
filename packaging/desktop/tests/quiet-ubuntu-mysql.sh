#!/usr/bin/env bash
# quiet-ubuntu-mysql.sh — 临时封掉本发行版的 system mysql（只在本次开机内生效）
# 原因：它被配成 13306 并与桌面包的固定端口冲突，且处于失败重启循环，
#      会间歇性占住端口，导致 provision 时好时坏。
set -uo pipefail
echo "=== 当前状态 ==="
systemctl is-active mysql 2>&1 || true
grep -rn -E '^\s*port\s*=' /etc/mysql/mysql.conf.d/ /etc/mysql/conf.d/ 2>/dev/null | head -5 || true
echo "=== 停止并 runtime-mask（重启后自动恢复） ==="
systemctl stop mysql 2>&1 || true
systemctl mask --runtime mysql 2>&1 || true
sleep 2
echo "active=$(systemctl is-active mysql 2>&1)"
echo "13306 监听数=$(ss -ltnH 'sport = :13306' 2>/dev/null | wc -l)"
