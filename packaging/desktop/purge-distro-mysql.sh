#!/usr/bin/env bash
# purge-distro-mysql.sh — 彻底移除发行版自带的 mysql-server 元包。
# 它每次 dpkg 触发都会去 bind 3306（WSL mirrored 下被宿主 MySQL80 占用）而失败，
# 让 apt 一直处于「有包未配置」状态；MediTrust 只用 runtime/mysql 的独立实例。
set -uo pipefail
export DEBIAN_FRONTEND=noninteractive
dpkg --purge --force-all mysql-server-8.0 >/dev/null 2>&1 || true
dpkg --purge --force-all mysql-server >/dev/null 2>&1 || true
dpkg --configure -a >/dev/null 2>&1 || true
apt-mark hold mysql-server mysql-server-8.0 >/dev/null 2>&1 || true
echo "=== dpkg 状态 ==="
dpkg -l | grep -E 'mysql' | awk '{print $1, $2, $3}'
echo "=== apt 一致性 ==="
apt-get -f install -y --no-install-recommends >/dev/null 2>&1 && echo "  apt 已一致" || echo "  apt 仍不一致"
