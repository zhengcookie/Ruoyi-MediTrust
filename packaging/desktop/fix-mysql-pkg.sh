#!/bin/sh
# 修掉 mysql-server 元包 postinst 失败：WSL mirrored 网络下发行版自带 mysql 会去抢
# 宿主机的 3306（被 Windows 的 MySQL80 占用）而失败。MediTrust 用独立端口 13306
# 与独立 datadir，因此这里只保留 mysql-server-core（mysqld 二进制 + share/ + plugin/）。
set -eu
export DEBIAN_FRONTEND=noninteractive

echo "[fix] 移除失败的 mysql-server 元包（保留 mysql-server-core-8.0）"
dpkg --remove --force-remove-reinstreq mysql-server-8.0 2>&1 | tail -5 || true
dpkg --remove --force-remove-reinstreq mysql-server 2>&1 | tail -5 || true

echo "[fix] 清理残留配置状态"
dpkg --configure -a 2>&1 | tail -10 || true

echo "[fix] 校验"
dpkg -l | grep -E 'mysql' | awk '{print $1, $2, $3}' || true
echo "--- 二进制 ---"
/usr/sbin/mysqld --version || true
ls -d /usr/share/mysql* /usr/lib/mysql/plugin 2>&1 | head
