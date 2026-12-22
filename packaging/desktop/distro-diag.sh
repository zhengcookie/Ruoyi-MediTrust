#!/bin/sh
echo "=== 已安装关键包 ==="
dpkg -l | grep -E 'mysql|redis|openjdk' | awk '{print $1, $2, $3}' || true
echo "=== 二进制 ==="
ls -l /usr/sbin/mysqld /usr/bin/redis-server /usr/lib/jvm 2>&1 | head -10
echo "=== mysql postinst 失败原因 ==="
tail -20 /var/log/mysql/error.log 2>/dev/null || echo "无 /var/log/mysql/error.log"
echo "=== dpkg 待配置 ==="
dpkg -l | awk '$1 ~ /^i[^i]/ || $1 ~ /^.[^i]/ {print $1, $2}' | head -10
