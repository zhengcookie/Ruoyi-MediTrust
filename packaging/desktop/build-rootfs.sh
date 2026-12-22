#!/usr/bin/env bash
# build-rootfs.sh — 制作 Windows 端离线导入用的 wsl/rootfs.tar
# 产物：packaging/desktop/out/rootfs.tar（含 systemd 配置、/opt/meditrust 空目录、常用基础包）
# 说明：本脚本需在已有可用的 Linux 环境（原生或 WSL）中执行，且需要网络或本地 deb 缓存。
set -euo pipefail
OUT_DIR="${1:-/home/zheng/rootfs-out}"
BASE_IMG_URL="https://cloud-images.ubuntu.com/minimal/releases/noble/release/ubuntu-24.04-minimal-cloudimg-amd64-root.tar.xz"
IMG="$OUT_DIR/base-rootfs.tar.xz"
WORK="$OUT_DIR/work"

mkdir -p "$OUT_DIR"

if [[ ! -s "$IMG" ]]; then
    echo "[rootfs] 下载 Ubuntu 24.04 最小 cloud image rootfs ..."
    curl -fL --retry 3 -o "$IMG" "$BASE_IMG_URL"
fi

echo "[rootfs] 解包 ..."
rm -rf "$WORK"
mkdir -p "$WORK"
tar -xJf "$IMG" -C "$WORK"

echo "[rootfs] 写入 wsl.conf（启用 systemd、默认 root）..."
mkdir -p "$WORK/etc"
cat > "$WORK/etc/wsl.conf" <<'EOF'
[boot]
systemd=true

[user]
default=root

[interop]
enabled=true
appendWindowsPath=false
EOF

echo "[rootfs] 预建安装目录 ..."
mkdir -p "$WORK/opt/meditrust"

echo "[rootfs] 确保必要目录与权限 ..."
mkdir -p "$WORK/var/lib/mysql" "$WORK/var/lib/redis"
chmod 755 "$WORK/opt/meditrust"

echo "[rootfs] 打 tar ..."
tar -C "$WORK" -cf "$OUT_DIR/rootfs.tar" .

echo "[rootfs] 产物：$OUT_DIR/rootfs.tar $(du -h "$OUT_DIR/rootfs.tar" | cut -f1)"
