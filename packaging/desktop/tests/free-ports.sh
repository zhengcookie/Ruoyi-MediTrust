#!/usr/bin/env bash
# free-ports.sh — 彻底释放桌面包默认端口（在任意发行版里跑，作用于本发行版）
#   1) 先杀 manager.sh：老版本 manager 不带 target 判断，会把刚停掉的服务又拉起来
#   2) 再停 meditrust.target
#   3) 清掉旧 demo 链与残留的 /opt/meditrust 运行时进程
set -uo pipefail
echo "[free-ports] $(hostname) 开始"

# 1) manager（按进程名找，pid 文件可能已丢）
pkill -f 'scripts/manager.sh' 2>/dev/null && echo "  已杀 manager.sh" || echo "  无 manager.sh"
# 2) systemd 单元
systemctl stop meditrust.target 2>/dev/null || true
# 3) 旧 demo 链
pkill -f 'meditrust-demo-chain' 2>/dev/null && echo "  已杀 demo 链" || true
# 4) 残留的包内运行时进程（单元停完还活着的孤儿）
pkill -f '/opt/meditrust/runtime/' 2>/dev/null && echo "  已杀残留运行时" || true
sleep 3
left=0
for p in 13306 16379 20200 30300 8545; do
    n="$(ss -ltnH "sport = :$p" 2>/dev/null | wc -l)"
    [[ "$n" != "0" ]] && { echo "  :$p 仍被占用（$n）"; left=1; }
done
[[ $left -eq 0 ]] && echo "  [ok] 五个端口都空闲" || echo "  [warn] 仍有占用"
