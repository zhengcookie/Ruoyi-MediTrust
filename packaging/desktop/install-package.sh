#!/usr/bin/env bash
# install-package.sh — 把发行包骨架（app/scripts/config/systemd/desktop/MediTrust.sh/seed）
# 装进 /opt/meditrust，并把 CRLF 全部转成 LF。
# 保护性约定：runtime/（已由 stage-runtime.sh 就位）、app/conf 与 app/account
# （链证书与账号私钥，属运行期资产）、data/ 一律不被覆盖。
set -euo pipefail
SRC="${SRC:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust}"
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"

mkdir -p "$PREFIX"
TMP="$(mktemp -d)"
for keep in conf account; do
    [ -d "$PREFIX/app/$keep" ] && cp -a "$PREFIX/app/$keep" "$TMP/$keep"
done

for d in app scripts config systemd desktop; do
    [ -d "$SRC/$d" ] || { echo "[install] 缺少 $SRC/$d" >&2; exit 1; }
    rm -rf "$PREFIX/$d"
    cp -a "$SRC/$d" "$PREFIX/$d"
done
[ -f "$SRC/MediTrust.sh" ] && cp -a "$SRC/MediTrust.sh" "$PREFIX/MediTrust.sh"
[ -d "$SRC/LICENSES" ] && { rm -rf "$PREFIX/LICENSES"; cp -a "$SRC/LICENSES" "$PREFIX/LICENSES"; }

if [ -d "$SRC/runtime/seed" ]; then
    mkdir -p "$PREFIX/runtime/seed"
    cp -a "$SRC/runtime/seed/." "$PREFIX/runtime/seed/"
fi

for keep in conf account; do
    if [ -d "$TMP/$keep" ]; then
        rm -rf "$PREFIX/app/$keep"
        cp -a "$TMP/$keep" "$PREFIX/app/$keep"
    fi
done
rm -rf "$TMP"

# 链证书以 data/fisco/sdk 为准（发行包里的 app/conf 可能来自旧链）。
if [ -f "$PREFIX/data/fisco/sdk/sdk.crt" ]; then
    mkdir -p "$PREFIX/app/conf"
    cp -a "$PREFIX/data/fisco/sdk/." "$PREFIX/app/conf/"
    echo "[install] 已用 data/fisco/sdk 还原链证书"
fi

echo "[install] 转 LF 并设执行位"
find "$PREFIX/scripts" "$PREFIX/systemd" -type f 2>/dev/null | while read -r f; do
    sed -i 's/\r$//' "$f"
done
[ -f "$PREFIX/MediTrust.sh" ] && sed -i 's/\r$//' "$PREFIX/MediTrust.sh"
chmod +x "$PREFIX/scripts/"*.sh "$PREFIX/scripts/lib/"*.sh "$PREFIX/MediTrust.sh" 2>/dev/null || true

mkdir -p "$PREFIX/data"/mysql "$PREFIX/data"/redis "$PREFIX/data"/fisco \
         "$PREFIX/data"/secrets "$PREFIX/data"/run "$PREFIX/data"/logs "$PREFIX/data"/uploads
mkdir -p "$PREFIX/app/account"

echo "[install] 结果"
ls "$PREFIX"
echo "--- seed ---"
ls "$PREFIX/runtime/seed" | head
