#!/usr/bin/env bash
# assemble.sh — 把发行包骨架 + 运行时 + 新链装到 /opt/meditrust（root）
set -euo pipefail
SRC=/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust
STAGE=/home/zheng/mt-stage/meditrust
PKG=/home/zheng/pkg
DST=/opt/meditrust

[[ "$DST" == "/opt/meditrust" ]] || { echo "非预期目标: $DST" >&2; exit 1; }
[[ -d "$SRC" && -d "$STAGE" && -d "$PKG" ]] || { echo "源目录缺失" >&2; exit 1; }

echo "[assemble] 清理旧目标并创建 $DST"
rm -rf "$DST"
mkdir -p "$DST"

echo "[assemble] 应用与脚本"
for d in app scripts systemd config desktop; do
    cp -a "$SRC/$d" "$DST/$d"
done
cp -a "$SRC/MediTrust.sh" "$DST/MediTrust.sh"

echo "[assemble] 运行时（jre/mysql/redis）"
mkdir -p "$DST/runtime"
cp -a "$STAGE/jre" "$DST/runtime/jre"
cp -a "$STAGE/mysql" "$DST/runtime/mysql"
cp -a "$STAGE/redis" "$DST/runtime/redis"

# mysqld 需要 share/（错误信息、字符集、初始化 SQL）与 plugin/（认证/存储引擎插件），
# 只抽二进制会因 basedir 缺件启动失败。
echo "[assemble] MySQL 运行必需资源（share / plugin）"
for d in /usr/share/mysql /usr/share/mysql-common; do
    [[ -d "$d" ]] && cp -a "$d" "$DST/runtime/mysql/share/$(basename "$d")"
done
[[ -d /usr/lib/mysql/plugin ]] && cp -a /usr/lib/mysql/plugin "$DST/runtime/mysql/plugin"
ls -d "$DST/runtime/mysql/share" "$DST/runtime/mysql/plugin" 2>/dev/null || \
    echo "[assemble] 警告：未找到 share/ 或 plugin/，mysqld 可能无法启动" >&2

echo "[assemble] 新链（二进制 + 节点目录 + 匹配的 SDK 证书）"
cp -a "$PKG/runtime/fisco-node" "$DST/runtime/fisco-node"
mkdir -p "$DST/data/fisco"
cp -a "$PKG/data/fisco/config.ini" "$DST/data/fisco/config.ini"
# 只允许本机访问：channel / JSON-RPC 绑回环（幂等）
sed -i \
    -e 's/^\( *channel_listen_ip *=\).*/\1 127.0.0.1/' \
    -e 's/^\( *jsonrpc_listen_ip *=\).*/\1 127.0.0.1/' \
    "$DST/data/fisco/config.ini"
cp -a "$PKG/data/fisco/conf" "$DST/data/fisco/conf"
mkdir -p "$DST/data/fisco/data"
cp -a "$PKG/app/conf/ca.crt" "$DST/app/conf/ca.crt"
cp -a "$PKG/app/conf/sdk.crt" "$DST/app/conf/sdk.crt"
cp -a "$PKG/app/conf/sdk.key" "$DST/app/conf/sdk.key"

echo "[assemble] 数据目录"
mkdir -p "$DST/data"/{mysql,redis,fisco,secrets,run,logs,uploads}

chmod +x "$DST/MediTrust.sh" "$DST"/scripts/*.sh "$DST"/scripts/lib/*.sh
chmod +x "$DST/runtime/fisco-node/fisco-bcos" 2>/dev/null || true

echo "[assemble] 完成："
du -sh "$DST"/* | sort -k2
