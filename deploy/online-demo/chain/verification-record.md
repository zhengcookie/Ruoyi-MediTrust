# Online-demo chain verification record (#93)

## Scope
- Ticket: #93 (subtask of spec #92)
- Goal: rebuild a BRAND NEW demo FISCO-BCOS chain in existing WSL Ubuntu, deploy ONLY `MedicalEvidence`, verify real block production + real tx.
- Constraints: no leaked historical node config/SDK certs/account private keys reused; node config/certs/keys stay LOCAL only (not in git); do not touch `deploy/local-demo/`; do not touch contract logic.

## Environment (measured)
- Host WSL: `Linux DESKTOP-PMQDEEQ 6.6.87.2-microsoft-standard-WSL2 #1 SMP PREEMPT_DYNAMIC Thu Jun  5 18:30:46 UTC 2025 x86_64 GNU/Linux` (Ubuntu, WSL2)
- FISCO-BCOS binary: `/home/zheng/fisco/fisco-bcos` (existing local binary; no download)
- FISCO-BCOS version (`fisco-bcos -v` / RPC `getClientVersion`): **2.9.1** (Build Time 20220922 08:57:35, Build Type Linux/g++/Release, Git Commit 83a87ad749475c0edcc6d5ce2dabd328a36d3bae, Chain Id 1)
- build_chain.sh: `/home/zheng/fisco/build_chain.sh` (supports `-l ip:nodeNum`)
- Java (WSL): `openjdk 11.0.33.1 2026-11-17` (for console)
- Existing (untouched) node already running on 127.0.0.1:8545 / 20200 / 30300 (pid 133, webase-front on 5002) — left running; demo chain uses different ports.

## New demo chain (LOCAL ONLY, not in git)
- Demo dir (local): `$HOME/meditrust-demo-chain` (=/home/zheng/meditrust-demo-chain)
- Nodes dir: `$HOME/meditrust-demo-chain/nodes` (generated config/certs/keys live here; **do not commit**)
- Console (local copy): `$HOME/meditrust-demo-chain/console`
- SDK certs (local): `$HOME/meditrust-demo-chain/nodes/127.0.0.1/sdk` (ca.crt/sdk.crt/sdk.key + node certs under nodes/...)
- Node config (local): `$HOME/meditrust-demo-chain/nodes/127.0.0.1/node0/config.ini`

## Rebuild result (actual)
- Command: `bash deploy/online-demo/chain/rebuild-demo-chain.sh` (from repo; runs in WSL)
- Path used:
  1. **Single-node attempt FIRST**: `build_chain.sh -l "127.0.0.1:1" -p 30310,20210,8555 -e /home/zheng/fisco/fisco-bcos -o nodes` (run from `$DEMO_DIR`) — **SUCCEEDED** (build + start + RPC responsive).
  2. No fallback needed.
- Final mode: **single-1 (1 node)**
- Ports (demo, no conflict with existing node): P2P 30310, Channel 20210, JSON-RPC 127.0.0.1:8555
- Process (measured): `fisco-bcos .../meditrust-demo-chain/nodes/127.0.0.1/node0/../fisco-bcos -c config.ini` PID (ephemeral, see ps) RSS ~30 MB, %MEM ~0.3 (on 7.6Gi host) — single fisco-bcos process
- Disk: demo dir ~231M, nodes ~179M (includes binary copy + generated artifacts)
- Host memory snapshot: total 7.6Gi, used 1.5Gi, available 6.1Gi

## Real block / tx verification (actual)
- RPC endpoint: `http://127.0.0.1:8555` (FISCO JSON-RPC, group 1)
- `getClientVersion`: 2.9.1 / Chain Id 1 (confirmed)
- `getBlockNumber` (after deploy): **0x1** after fresh deploy (real block production observed; block advanced from 0x0 to 0x1 on deploy tx)
- `getPeers`: `[]` (expected for single-node)
- Contract deployed: **MedicalEvidence** (solidity 0.4.25, project source `HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalEvidence.sol`) via local console `deploy MedicalEvidence`.
- **New demo contract address (for #94 config, NOT a secret):** `0xe235b36584d1f6e172e59f32c08221996241d384`
- **Deploy tx hash (real tx):** `0xe5beff3a2ce2685f469decd2cd3067b4ff7fce6c3d15f4c0c7c85bf863afe8ff`
- `getTransactionReceipt`: blockNumber 0x1, status **0x0 (success)**, gasUsed 0x1021ff, contractAddress matches, from deployer account.
- Deployer account (fresh, local-only): `0xc1611bad4bac50710cc80dfe584be3bf0a94af03` (generated via console `newAccount`; private key file stays under local `$DEMO_DIR/console/account/`, NOT in git). A previously copied historical console account key (old leaked local template account 0xd209...3108) was detected during the first manual run and deleted before deployment; the deploy script now always deletes copied *.pem keys and generates a fresh account. Final deploy used the fresh account.

## Key/cert handling (no secrets in git)
- **No private keys / cert PEM contents / node.key / sdk.key committed.**
- Node+SDK certs and node private keys generated fresh by build_chain.sh under `$HOME/meditrust-demo-chain/nodes/` (local).
- Fresh deployment account generated locally; private key path (local only): `$HOME/meditrust-demo-chain/console/account/ecdsa/0x993d995346c56c71ec621bc8da47e856fad88c01.pem` (content NOT recorded).
- Historical leaked key material was NOT reused. The old console account (`0xd209...3108`) that existed in a local console template was removed before deployment.
- `.gitignore` updated to ignore `deploy/online-demo/.env`, `deploy/online-demo/.env.*`, and common key/cert patterns under `deploy/online-demo/`.

## Repro scripts (committed)
- `deploy/online-demo/chain/rebuild-demo-chain.sh` — rebuilds chain in WSL (single-node first, fallback to 4-node; refuses to build inside repo; local-only output).
- `deploy/online-demo/chain/deploy-evidence-contract.sh` — copies console template locally, refreshes config/contract, generates a fresh account, deploys MedicalEvidence, records address/tx to local `$DEMO_DIR/deploy.env` (no keys).

## Notes / limits
- Single-node worked on this machine (FISCO 2.9.1). The rebuild script keeps a 4-node fallback for portability.
- The chain runs on localhost-only RPC (127.0.0.1:8555) and is not exposed publicly.
- Contract address above is the demo-chain address for #94 wiring; it is chain-local and not a secret value like a private key.
