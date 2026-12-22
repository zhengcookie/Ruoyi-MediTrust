#!/usr/bin/env bash
# gen-secrets.sh — 生成并持久化桌面端所需密钥到 data/secrets/meditrust.env
# 幂等：已存在则保留原值（签名主密钥绝不能重新生成，否则已存库的
# sign_priv_key_cipher 无法解密）。
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
SECRETS_DIR="${PREFIX}/data/secrets"
SECRETS_FILE="${SECRETS_DIR}/meditrust.env"

[[ "$SECRETS_DIR" == */data/secrets ]] || { echo "非预期密钥目录: $SECRETS_DIR" >&2; exit 1; }
mkdir -p "$SECRETS_DIR"
chmod 700 "$SECRETS_DIR"

if [[ -f "$SECRETS_FILE" ]]; then
    echo "[secrets] 已存在，保持原值：${SECRETS_FILE}"
    exit 0
fi

rand_b64() { openssl rand -base64 "$1" | tr -d '\n'; }
rand_hex() { openssl rand -hex "$1" | tr -d '\n'; }

DB_PASSWORD="$(rand_hex 16)"
DRUID_PASSWORD="$(rand_hex 16)"
JWT_SECRET="$(rand_b64 48)"
SIGN_MASTER_KEY="$(rand_hex 32)"

umask 077
cat > "$SECRETS_FILE" <<EOF
# MediTrust 桌面端密钥（首次启动自动生成，勿提交、勿随包分发）
# 重新生成会让已加密的医生签名私钥无法解密，因此本文件必须随 data/ 一起保留。
DB_PASSWORD=${DB_PASSWORD}
DRUID_PASSWORD=${DRUID_PASSWORD}
JWT_SECRET=${JWT_SECRET}
MEDITRUST_SIGN_MASTER_KEY=${SIGN_MASTER_KEY}
EOF
chmod 600 "$SECRETS_FILE"
echo "[secrets] 已生成：${SECRETS_FILE}"
