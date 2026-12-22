#!/usr/bin/env bash
echo "=== mysqld.err (tail 40) ==="
tail -40 /opt/meditrust/data/logs/mysqld.err 2>/dev/null || echo "无 mysqld.err"
echo "=== my.cnf ==="
cat /opt/meditrust/data/mysql/my.cnf 2>/dev/null
echo "=== datadir ==="
ls -la /opt/meditrust/data/mysql 2>/dev/null | head -20
echo "=== 直接试初始化（不写日志文件，错误打到 stderr） ==="
rm -rf /opt/meditrust/data/mysql/data
timeout 120 /opt/meditrust/runtime/mysql/mysqld --defaults-file=/opt/meditrust/data/mysql/my.cnf \
    --initialize-insecure --log-error-verbosity=3 2>&1 | tail -25
echo "=== exit=$? ==="
