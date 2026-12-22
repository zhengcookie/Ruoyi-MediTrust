PORT=$(cat /opt/meditrust/data/run/backend.port); B="http://127.0.0.1:$PORT"
for p in / /index /index.html /prod-api/captchaImage /favicon.ico; do
  echo "--- GET $p ---"
  curl -s -o /dev/null -w 'status=%{http_code} type=%{content_type} size=%{size_download}\n' -m 15 "$B$p"
done
echo "=== app/dist layout ==="
ls /opt/meditrust/app/dist | head
echo "=== jar static html entries ==="
/opt/meditrust/runtime/jre/bin/jar tf /opt/meditrust/app/ruoyi-admin.jar 2>/dev/null | grep -E '^BOOT-INF/classes/(static|templates)/' | head -15
echo "=== static-locations config ==="
grep -nE 'static|resources|dist|index' /opt/meditrust/app/application-desktop.yml