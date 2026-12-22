RPC() { curl -s -m 15 -X POST http://127.0.0.1:8545 -H 'Content-Type: application/json' -d "$1"; }
for b in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
  H=$(printf '0x%x' $b)
  out=$(RPC "{\"jsonrpc\":\"2.0\",\"method\":\"getBlockByNumber\",\"params\":[1,\"$H\",true],\"id\":1}")
  if echo "$out" | grep -q '"result":null'; then continue; fi
  echo "block $H: $(echo "$out" | head -c 200)"
done