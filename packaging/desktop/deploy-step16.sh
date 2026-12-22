systemctl restart meditrust-backend.service
for i in $(seq 1 90); do
  PORT=$(cat /opt/meditrust/data/run/backend.port 2>/dev/null || echo "")
  if [[ -n "$PORT" ]] && curl -s -m 2 "http://127.0.0.1:$PORT/captchaImage" | grep -q uuid; then
    echo "ready port=$PORT"; break
  fi
  sleep 1
done
PORT=$(cat /opt/meditrust/data/run/backend.port)
B="http://127.0.0.1:$PORT"
echo "--- static probe ---"
curl -s -o /dev/null -w '/index.html status=%{http_code} size=%{size_download} type=%{content_type}\n' "$B/index.html"
curl -s -m 10 "$B/index.html" | head -c 300; echo
echo "--- new chunk hash ---"
curl -s -m 10 "$B/index.html" | grep -o 'assets/index-[A-Za-z0-9_-]*\.js' | head -1