set -uo pipefail
P=/opt/meditrust
cp -f /mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/packaging/desktop/config/application-desktop.yml $P/app/application-desktop.yml
echo "=== 已写入 fisco.contractAddress ==="
grep -n -A3 'contractAddress' $P/app/application-desktop.yml
echo "=== 重启后端 ==="
systemctl restart meditrust-backend
for i in $(seq 1 40); do
  f=$P/data/run/backend.port
  if [ -s "$f" ] && systemctl is-active --quiet meditrust-backend; then echo "  端口=$(cat $f) 等待=${i}s"; break; fi
  sleep 1
done
sleep 3
PORT=$(cat $P/data/run/backend.port)
echo "=== 登录 ==="
UUID=$(curl -s "http://127.0.0.1:$PORT/captchaImage" | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')
CODE=$(grep -rl "captcha_codes:$UUID" $P/data/run 2>/dev/null | head -1)
echo "  uuid=$UUID"