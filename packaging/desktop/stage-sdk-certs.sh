#!/usr/bin/env bash
# stage-sdk-certs.sh — 把已建链的 SDK 证书另存到 data/fisco/sdk（重装 app/ 时的还原源）
set -euo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
SRC="${1:-/root/fisco-build/fisco-built/127.0.0.1/sdk}"
mkdir -p "${PREFIX}/data/fisco/sdk"
cp -a "${SRC}/ca.crt" "${SRC}/sdk.crt" "${SRC}/sdk.key" "${PREFIX}/data/fisco/sdk/"
ls -l "${PREFIX}/data/fisco/sdk"
