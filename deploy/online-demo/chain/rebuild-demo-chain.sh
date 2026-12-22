#!/usr/bin/env bash
set -euo pipefail

# Rebuild a BRAND NEW MediTrust demo FISCO-BCOS chain (local-only).
# - Builds under a LOCAL directory (NOT inside the repo) so node configs/certs/keys
#   are never committed.
# - Tries SINGLE-NODE first (build_chain.sh -l 127.0.0.1:1). If single-node
#   fails to start / respond to RPC, falls back to 4-node.
# - Uses existing local fisco-bcos binary (no download) by default.
#
# Usage (WSL):
#   bash deploy/online-demo/chain/rebuild-demo-chain.sh
# Optional env:
#   DEMO_DIR     default: $HOME/meditrust-demo-chain
#   FISCO_BIN    default: $HOME/fisco-dl/fisco-bcos
#   BUILD_CHAIN  default: $HOME/fisco-dl/build_chain.sh
#   P2P_PORT     default: 30310  (avoids conflict with existing node on 30300)
#   CHANNEL_PORT default: 20210
#   RPC_PORT     default: 8555
#   FORCE_MULTI=1  skip single-node attempt and build 4-node directly

DEMO_DIR="${DEMO_DIR:-$HOME/meditrust-demo-chain}"
FISCO_BIN="${FISCO_BIN:-$HOME/fisco-dl/fisco-bcos}"
BUILD_CHAIN="${BUILD_CHAIN:-$HOME/fisco-dl/build_chain.sh}"
P2P_PORT="${P2P_PORT:-30310}"
CHANNEL_PORT="${CHANNEL_PORT:-20210}"
RPC_PORT="${RPC_PORT:-8555}"
FORCE_MULTI="${FORCE_MULTI:-0}"

log() { echo "[rebuild-demo-chain] $*"; }
die() { echo "[rebuild-demo-chain][ERROR] $*" >&2; exit 1; }

[[ -x "$BUILD_CHAIN" ]] || die "build_chain.sh not found/executable: $BUILD_CHAIN"
[[ -x "$FISCO_BIN" ]] || die "fisco-bcos binary not found/executable: $FISCO_BIN"

# Safety: never build inside the repo working tree.
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_HINT="$(cd "$SCRIPT_DIR/../../.." 2>/dev/null && pwd || true)"
case "$DEMO_DIR" in
  "$REPO_HINT"*) die "DEMO_DIR must NOT be inside the repo: $DEMO_DIR" ;;
esac

mkdir -p "$DEMO_DIR"
NODES_DIR="$DEMO_DIR/nodes"

rpc_call() {
  local method="$1"
  curl -sS -X POST --data '{"jsonrpc":"2.0","method":"'"$method"'","params":[1],"id":1}' \
    "http://127.0.0.1:$RPC_PORT" 2>/dev/null || true
}

build_nodes() {
  local node_num="$1"
  # Never delete a node directory while its processes may still be running: stop them first
  # and wait until they are gone (they would keep the configured ports and corrupt the rebuild).
  stop_nodes
  local i
  for i in $(seq 1 20); do
    pgrep -f "$NODES_DIR/" >/dev/null 2>&1 || break
    sleep 1
  done
  if pgrep -f "$NODES_DIR/" >/dev/null 2>&1; then
    die "old FISCO nodes under $NODES_DIR are still running; refusing to delete their files"
  fi
  rm -rf "$NODES_DIR"
  mkdir -p "$DEMO_DIR"
  log "Building ${node_num}-node chain at $NODES_DIR (p2p=$P2P_PORT channel=$CHANNEL_PORT rpc=$RPC_PORT)"
  # Run from DEMO_DIR so relative -o path resolves locally (not caller cwd).
  (cd "$DEMO_DIR" && bash "$BUILD_CHAIN" -l "127.0.0.1:${node_num}" -p "$P2P_PORT,$CHANNEL_PORT,$RPC_PORT" -e "$FISCO_BIN" -o nodes)
}

start_nodes() {
  bash "$NODES_DIR/127.0.0.1/start_all.sh"
}

stop_nodes() {
  if [[ -x "$NODES_DIR/127.0.0.1/stop_all.sh" ]]; then
    bash "$NODES_DIR/127.0.0.1/stop_all.sh" || true
  fi
  # stop_all.sh only stops nodes it knows about; also terminate any process started from this
  # node directory so a half-stopped chain cannot survive into the rebuild.
  if [[ -d "$NODES_DIR" ]]; then
    pkill -f "$NODES_DIR/" 2>/dev/null || true
  fi
}

wait_for_rpc() {
  local tries="$1" i resp
  for i in $(seq 1 "$tries"); do
    resp=$(rpc_call getBlockNumber)
    if echo "$resp" | grep -q '"result"'; then
      echo "$resp"
      return 0
    fi
    sleep 1
  done
  return 1
}

MODE=""
if [[ "$FORCE_MULTI" == "1" ]]; then
  log "FORCE_MULTI=1 -> building 4-node chain"
  build_nodes 4
  start_nodes
  MODE="multi-4"
else
  log "Attempting SINGLE-NODE chain (1 node) first"
  set +e
  build_nodes 1
  BUILD_RC=$?
  set -e
  if [[ $BUILD_RC -ne 0 ]]; then
    log "Single-node build failed (rc=$BUILD_RC), falling back to 4-node"
    build_nodes 4
    start_nodes
    MODE="multi-4-fallback-build"
  else
    set +e
    start_nodes
    START_RC=$?
    set -e
    if [[ $START_RC -ne 0 ]]; then
      log "Single-node start failed (rc=$START_RC), falling back to 4-node"
      stop_nodes
      build_nodes 4
      start_nodes
      MODE="multi-4-fallback-start"
    else
      sleep 2
      if RPC_RESP=$(wait_for_rpc 20); then
        MODE="single-1"
        log "Single-node RPC is responsive: $RPC_RESP"
      else
        log "Single-node RPC not responsive, falling back to 4-node"
        stop_nodes
        build_nodes 4
        start_nodes
        MODE="multi-4-fallback-norpc"
      fi
    fi
  fi
fi

sleep 2
FINAL_BLK=$(rpc_call getBlockNumber)
PEERS=$(rpc_call getPeers)
CLIENT_VER=$(rpc_call getClientVersion)
log "MODE=$MODE"
log "RPC getBlockNumber: $FINAL_BLK"
log "RPC getPeers: $PEERS"
log "RPC getClientVersion: $CLIENT_VER"
log "Nodes dir: $NODES_DIR (LOCAL ONLY - do NOT commit)"
log "SDK certs: $NODES_DIR/127.0.0.1/sdk"
log "Node config: $NODES_DIR/127.0.0.1/node0/config.ini"
log "Stop: bash $NODES_DIR/127.0.0.1/stop_all.sh"

# write a small local status file (inside DEMO_DIR, not repo)
{
  echo "mode=$MODE"
  echo "rpc_port=$RPC_PORT"
  echo "channel_port=$CHANNEL_PORT"
  echo "p2p_port=$P2P_PORT"
  echo "nodes_dir=$NODES_DIR"
  printf 'blockNumber_response=%s\n' "$(echo "$FINAL_BLK" | tr -d '\n' | tr "'" "_")"
  printf 'peers_response=%s\n' "$(echo "$PEERS" | tr -d '\n' | tr "'" "_")"
  printf 'clientVersion_response=%s\n' "$(echo "$CLIENT_VER" | tr -d '\n' | tr "'" "_")"
  echo "fisco_bin=$FISCO_BIN"
  echo "build_chain=$BUILD_CHAIN"
  echo "built_at=$(date -Iseconds)"
} > "$DEMO_DIR/status.env"
log "Wrote $DEMO_DIR/status.env (local only)"
