echo "=== fisco unit ==="; cat /etc/systemd/system/meditrust-fisco.service
echo "=== data/fisco tree ==="; find /opt/meditrust/data/fisco -maxdepth 2 | head -20
echo "=== config.ini (storage/cert) ==="; grep -nE '^\[|path|type|leveldb' /opt/meditrust/data/fisco/config.ini | head -20
echo "=== conf dir ==="; ls /opt/meditrust/data/fisco/conf