#!/bin/sh
# 在全新导入的发行版里一次性配置 wsl.conf（幂等）
set -e
cat > /etc/wsl.conf <<'EOF'
[boot]
systemd=true

[user]
default=root

[interop]
enabled=true
appendWindowsPath=false
EOF
mkdir -p /opt/meditrust /var/lib/mysql /var/lib/redis
echo "[distro] wsl.conf 已写入"
cat /etc/wsl.conf
