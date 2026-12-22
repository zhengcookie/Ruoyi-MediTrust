#!/bin/sh
# 在 MediTrust 发行版里安装运行时依赖（幂等），并关掉发行版自带的自动启动服务，
# 因为 MySQL / Redis 由 meditrust.target 的专属 unit 用独立数据目录管理。
set -eu
export DEBIAN_FRONTEND=noninteractive

echo "[runtime] apt update ..."
apt-get update -y

echo "[runtime] 安装 openjdk-11 / mysql / redis / 基础工具 ..."
apt-get install -y --no-install-recommends \
    openjdk-11-jre-headless \
    mysql-server \
    redis-server \
    ca-certificates \
    curl \
    iproute2 \
    libharfbuzz0b \
    libfreetype6 \
    fontconfig \
    fonts-dejavu-core \
    tar

echo "[runtime] 关闭发行版自带服务（避免与 meditrust 专属实例抢端口）"
systemctl disable --now mysql 2>/dev/null || true
systemctl disable --now redis-server 2>/dev/null || true
systemctl disable --now mysql.service 2>/dev/null || true

echo "[runtime] 版本确认"
/usr/lib/jvm/java-11-openjdk-amd64/bin/java -version 2>&1 | head -3 || true
/usr/sbin/mysqld --version || true
/usr/bin/redis-server --version || true

mkdir -p /opt/meditrust
echo "[runtime] 完成"
