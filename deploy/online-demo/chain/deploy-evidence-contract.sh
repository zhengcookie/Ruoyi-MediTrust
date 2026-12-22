#!/usr/bin/env bash
set -euo pipefail

# Deploy MedicalEvidence.sol to the local demo FISCO-BCOS chain (WSL).
# - Uses the project contract source (MedicalEvidence.sol, solidity 0.4.25).
# - Uses a LOCAL console copy under DEMO_DIR (never committed).
# - Generates a FRESH account for deployment (does not reuse historical keys).
# - Prints and records the new contract address + tx hash.
#
# Prereqs: demo chain running (rebuild-demo-chain.sh), Java 8+ on PATH, curl.
# Usage:
#   bash deploy/online-demo/chain/deploy-evidence-contract.sh
# Optional env:
#   DEMO_DIR      default: $HOME/meditrust-demo-chain
#   REPO_ROOT     default: repo root inferred from this script location
#   CONSOLE_REF   default: /home/zheng/fisco/home/zheng/fisco/nodes/127.0.0.1/console (local template)
#   CHANNEL_PORT  default: read from $DEMO_DIR/status.env, else 20210

DEMO_DIR="${DEMO_DIR:-$HOME/meditrust-demo-chain}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="${REPO_ROOT:-$(cd "$SCRIPT_DIR/../../.." && pwd)}"
CONSOLE_REF="${CONSOLE_REF:-/home/zheng/fisco/home/zheng/fisco/nodes/127.0.0.1/console}"
CONTRACT_SRC="$REPO_ROOT/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalEvidence.sol"
STATUS_ENV="$DEMO_DIR/status.env"

log() { echo "[deploy-evidence] $*"; }
die() { echo "[deploy-evidence][ERROR] $*" >&2; exit 1; }

[[ -f "$CONTRACT_SRC" ]] || die "Contract source not found: $CONTRACT_SRC"
[[ -d "$DEMO_DIR/nodes/127.0.0.1/sdk" ]] || die "Demo chain SDK not found. Run rebuild-demo-chain.sh first."
[[ -d "$CONSOLE_REF" ]] || die "Console template not found: $CONSOLE_REF (set CONSOLE_REF)"

CHANNEL_PORT="${CHANNEL_PORT:-}"
if [[ -z "$CHANNEL_PORT" && -f "$STATUS_ENV" ]]; then
  # shellcheck disable=SC1090
  source "$STATUS_ENV" || true
  CHANNEL_PORT="${channel_port:-}"
fi
CHANNEL_PORT="${CHANNEL_PORT:-20210}"

CONSOLE_DIR="$DEMO_DIR/console"
if [[ ! -x "$CONSOLE_DIR/start.sh" ]]; then
  log "Copying console template to $CONSOLE_DIR (local only)"
  rm -rf "$CONSOLE_DIR"
  cp -r "$CONSOLE_REF" "$CONSOLE_DIR"
fi

# Always refresh config + contract; never reuse historical account keys.
log "Refreshing console config/contract (fresh deploy)"
mkdir -p "$CONSOLE_DIR/contracts/solidity"
cat > "$CONSOLE_DIR/conf/config.toml" <<TOML
[cryptoMaterial]
certPath = "../nodes/127.0.0.1/sdk"

[network]
peers=["127.0.0.1:${CHANNEL_PORT}"]

[account]
keyStoreDir = "account"
accountFileFormat = "pem"

[threadPool]
maxBlockingQueueSize = "102400"
TOML

cp "$CONTRACT_SRC" "$CONSOLE_DIR/contracts/solidity/MedicalEvidence.sol"

# Remove any copied historical accounts, then generate a fresh one.
find "$CONSOLE_DIR/account" -type f -name "*.pem" -delete 2>/dev/null || true
find "$CONSOLE_DIR/account" -type f -name "*.pem.pub" -delete 2>/dev/null || true

cd "$CONSOLE_DIR"
log "Generating fresh deployment account (local only)"
set +e
NEW_OUT=$(bash console.sh newAccount 2>&1)
RC=$?
set -e
echo "$NEW_OUT" | tail -10
[[ $RC -eq 0 ]] || die "newAccount failed (rc=$RC)"
NEW_ACCT=$(echo "$NEW_OUT" | grep -oE '0x[0-9a-fA-F]{40}' | tail -1 || true)
[[ -n "$NEW_ACCT" ]] || die "Could not parse new account address"
log "New deploy account: $NEW_ACCT"

log "Deploying MedicalEvidence.sol..."
set +e
DEPLOY_OUT=$(bash console.sh deploy MedicalEvidence 2>&1)
RC=$?
set -e
echo "$DEPLOY_OUT" | tail -30
[[ $RC -eq 0 ]] || die "deploy failed (rc=$RC)"

TX=$(echo "$DEPLOY_OUT" | grep -oE 'transaction hash: 0x[0-9a-fA-F]+' | awk '{print $3}' | tail -1 || true)
ADDR=$(echo "$DEPLOY_OUT" | grep -oE 'contract address: 0x[0-9a-fA-F]+' | awk '{print $3}' | tail -1 || true)
[[ -n "$ADDR" ]] || die "Could not parse contract address from deploy output"
[[ -n "$TX" ]] || die "Could not parse tx hash from deploy output"

log "Contract address: $ADDR"
log "Deploy tx hash:   $TX"
log "Deploy account:   $NEW_ACCT"

# Record deployment locally (no private keys).
DEPLOY_ENV="$DEMO_DIR/deploy.env"
{
  echo "evidence_contract_address=$ADDR"
  echo "deploy_tx_hash=$TX"
  echo "deploy_account=$NEW_ACCT"
  echo "channel_port=$CHANNEL_PORT"
  echo "deployed_at=$(date -Iseconds)"
  echo "contract_source=$CONTRACT_SRC"
} > "$DEPLOY_ENV"
log "Wrote $DEPLOY_ENV (local only; no keys)"

log "Verify with: curl -sS -X POST --data '{\"jsonrpc\":\"2.0\",\"method\":\"getTransactionReceipt\",\"params\":[1,\"'"$TX"'\"],\"id\":1}' http://127.0.0.1:${RPC_PORT:-8555}"
