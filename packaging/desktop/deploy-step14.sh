cd /opt/meditrust/app && ls -la
echo "=== jar tf head ==="
/opt/meditrust/runtime/jre/bin/jar tf ruoyi-admin.jar | head -12
echo "=== count entries ==="
/opt/meditrust/runtime/jre/bin/jar tf ruoyi-admin.jar | wc -l
echo "=== static/html entries ==="
/opt/meditrust/runtime/jre/bin/jar tf ruoyi-admin.jar | grep -iE 'static/|index.html|\.js$' | head -12
echo "=== is jar zip? ==="
file ruoyi-admin.jar