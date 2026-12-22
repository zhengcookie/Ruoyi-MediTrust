set -uo pipefail
W=/root/fisco-console; mkdir -p $W; cd $W
for i in 1 2 3 4 5; do
  if [ -f console.tar.gz ] && tar -tzf console.tar.gz >/dev/null 2>&1; then echo "[ok] 压缩包完整"; break; fi
  echo "[retry $i] 续传 ..."
  curl -fL -C - --retry 3 --retry-delay 2 --connect-timeout 20 -o console.tar.gz \
    https://github.com/FISCO-BCOS/console/releases/download/v2.9.1/console.tar.gz -s -S
done
ls -l console.tar.gz
tar -tzf console.tar.gz | head -3