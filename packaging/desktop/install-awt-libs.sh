#!/usr/bin/env bash
# install-awt-libs.sh — 图形验证码走 java.awt，需要字体与 harfbuzz；
# 首次安装漏装会导致 /captchaImage 抛 UnsatisfiedLinkError: libharfbuzz.so.0。
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get install -y --no-install-recommends \
    libharfbuzz0b libfreetype6 fontconfig fonts-dejavu-core iproute2
echo "[awt] 已安装"
ldconfig -p | grep -E 'libharfbuzz\.so|libfreetype\.so' | head -4 || true
