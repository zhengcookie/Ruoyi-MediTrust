#!/usr/bin/env bash
# build-rootfs-tar.sh — 从“当前发行版”直接导出可离线导入的 wsl/rootfs.tar。
#
# 为什么不用 build-rootfs.sh 里的 Ubuntu cloud image：桌面包里的 mysql/redis/jre 是从
# 本机发行版抽出来的二进制（Ubuntu 26.04 构建），放进 24.04 的 rootfs 会因 glibc 版本
# 不足直接起不来。用同一发行版导出，才能保证运行时自洽。
#
# 一次性 tar（不落中间副本），排除开发垃圾与大而无用的部分：
#   /usr/lib/wsl      4.8G  GPU/DirectX 互操作库，服务器用途不需要
#   /usr/lib/jvm      258M  我们自己带 runtime/jre
#   /var/lib/mysql    数据库实例，启动器会重新初始化
#   /opt/meditrust    安装前缀，启动器会重新拷贝
#   /home /root       开发机残留
#   /usr/lib/modules  内核模块（WSL 用宿主内核）
#   /var/cache /var/log /tmp /var/lib/apt/lists
#
# 用法（WSL 内 root）：
#   bash build-rootfs-tar.sh [输出路径]
# 默认输出到 Windows 侧 build/desktop/MediTrust/wsl/rootfs.tar。
set -euo pipefail

OUT="${1:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust/wsl/rootfs.tar}"
mkdir -p "$(dirname "${OUT}")"

# 保证导入后 systemd 可用、默认用户是 root（启动器虽总用 -u root，但手工进容器时也需要）
if ! grep -q '^systemd=true' /etc/wsl.conf 2>/dev/null; then
    printf '[boot]\nsystemd=true\n' >> /etc/wsl.conf
fi
if ! grep -q '^default=root' /etc/wsl.conf 2>/dev/null; then
    sed -i '/^\[user\]/,/^\[/ s/^default=.*/default=root/' /etc/wsl.conf 2>/dev/null || true
    grep -q '^default=root' /etc/wsl.conf || printf '[user]\ndefault=root\n' >> /etc/wsl.conf
fi

echo "[rootfs] 打包 / → ${OUT}"
tar -C / \
    --exclude=./proc --exclude=./sys --exclude=./dev --exclude=./run --exclude=./mnt \
    --exclude=./tmp --exclude=./var/tmp --exclude=./var/cache --exclude=./var/log \
    --exclude=./var/lib/apt/lists --exclude=./var/lib/mysql --exclude=./var/lib/redis \
    --exclude=./opt/meditrust --exclude=./usr/lib/wsl --exclude=./usr/lib/jvm \
    --exclude=./usr/lib/modules --exclude=./home --exclude=./root \
    --exclude=./snap --exclude=./base.tar --exclude='./swapfile*' \
    --warning=no-file-changed --ignore-failed-read \
    -cf "${OUT}" . 2>/dev/null || true

echo "[rootfs] 产物 $(du -h "${OUT}" | cut -f1)"
echo "[rootfs] wsl.conf:"
grep -E '^\[|systemd|default' /etc/wsl.conf | sed 's/^/    /'
