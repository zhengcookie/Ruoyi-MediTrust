echo "=== yml prod-api ==="; grep -n 'prod-api' -r /opt/meditrust/app/*.yml /opt/meditrust/config/* 2>/dev/null | head
echo "=== jar classes with prod-api ==="
rm -rf /tmp/jx && mkdir -p /tmp/jx && cd /tmp/jx
/opt/meditrust/runtime/jre/bin/jar xf /opt/meditrust/app/ruoyi-admin.jar BOOT-INF/classes 2>/dev/null
grep -rl 'prod-api' BOOT-INF/classes 2>/dev/null | head
echo "=== IndexController refs ==="
grep -rl 'IndexController' BOOT-INF/classes 2>/dev/null | head
echo "=== static index.html in jar? ==="
ls -la BOOT-INF/classes/static 2>/dev/null | head -8