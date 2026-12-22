#!/bin/sh
# stage-runtime.sh — 从发行版已安装的包里抽取 jre / mysql / redis 到
# /opt/meditrust/runtime，使发行包不依赖目标机再装一次（Linux 与 WSL 同一套布局）。
set -eu
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
RT="$PREFIX/runtime"
mkdir -p "$RT"

echo "[stage] JRE"
rm -rf "$RT/jre"
cp -a /usr/lib/jvm/java-11-openjdk-amd64 "$RT/jre"
"$RT/jre/bin/java" -version 2>&1 | head -2

echo "[stage] MySQL"
rm -rf "$RT/mysql"
mkdir -p "$RT/mysql/share"
cp -a /usr/sbin/mysqld "$RT/mysql/mysqld"
for b in mysql mysqladmin mysqlcheck mysqldump mysqlimport mysqlshow; do
    [ -e "/usr/bin/$b" ] && cp -aL "/usr/bin/$b" "$RT/mysql/$b"
done
for d in /usr/share/mysql /usr/share/mysql-common; do
    [ -d "$d" ] && cp -a "$d" "$RT/mysql/share/$(basename "$d")"
done
[ -d /usr/lib/mysql/plugin ] && cp -a /usr/lib/mysql/plugin "$RT/mysql/plugin"
"$RT/mysql/mysqld" --version

echo "[stage] Redis"
rm -rf "$RT/redis"
mkdir -p "$RT/redis"
cp -aL /usr/bin/redis-server "$RT/redis/redis-server"
cp -aL /usr/bin/redis-cli "$RT/redis/redis-cli"
"$RT/redis/redis-server" --version

echo "[stage] 完成"
du -sh "$RT"/* | sort -k2
