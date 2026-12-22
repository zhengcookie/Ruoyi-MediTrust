R=/opt/meditrust/runtime/redis/redis-cli
best=""; bestttl=-1
for k in $($R -p 16379 --no-auth-warning --scan --pattern 'captcha_codes:*' 2>/dev/null); do
  t=$($R -p 16379 --no-auth-warning TTL "$k" | tr -d '\r')
  [[ "$t" =~ ^[0-9]+$ ]] || continue
  if [[ $t -gt $bestttl ]]; then bestttl=$t; best="$k"; fi
done
echo "KEY=$best TTL=$bestttl"
echo "VAL=$($R -p 16379 --no-auth-warning GET "$best" | tr -d '\r' | tr -d '"')"