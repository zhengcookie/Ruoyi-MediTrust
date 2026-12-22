set -uo pipefail
echo "=== blockNumber ==="
curl -s -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getBlockNumber","params":[1],"id":1}'; echo
echo "=== node version / group status ==="
curl -s -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getClientVersion","params":[],"id":1}'; echo
curl -s -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","method":"getTotalTransactionCount","params":[1],"id":1}'; echo
echo "=== node process ==="
systemctl is-active meditrust-fisco