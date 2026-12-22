set -a; . /opt/meditrust/data/secrets/meditrust.env; set +a
PORT=$(cat /opt/meditrust/data/run/backend.port); B="http://127.0.0.1:$PORT"
U=$(curl -s -m 15 $B/captchaImage | sed -n 's/.*"uuid":"\([^"]*\)".*/\1/p')
C=$(/opt/meditrust/runtime/redis/redis-cli -p 16379 --no-auth-warning GET "captcha_codes:$U" | tr -d '"' | tr -d '\r\n')
curl -s -m 20 -X POST $B/login -d "userName=doctor01&password=admin123&userType=2&code=$C&uuid=$U" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p'