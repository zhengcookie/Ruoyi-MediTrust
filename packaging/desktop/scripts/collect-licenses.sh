#!/usr/bin/env bash
# collect-licenses.sh — 从 WSL 里收集第三方许可文件，落到发行包 LICENSES/
# 发行包里只放了二进制，不带各自的 license 文本＝不合规；这里补上。
set -uo pipefail
PKG="${1:-/mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/build/desktop/MediTrust}"
OUT="${PKG}/LICENSES"
mkdir -p "${OUT}"

copy_first() { # $1=glob 前缀 $2=输出名
  local f
  f="$(ls -d $1 2>/dev/null | head -1 || true)"
  if [[ -n "${f}" && -f "${f}" ]]; then
    cp -f "${f}" "${OUT}/$2"
    echo "  [ok]   $2  <- ${f}"
  else
    echo "  [miss] $2  (${1})"
  fi
}

echo "收集许可文本："
copy_first '/usr/share/doc/mysql-server-8*/copyright'                        'MySQL-8.0-COPYRIGHT.txt'
copy_first '/usr/share/doc/redis-server/copyright'                          'Redis-COPYRIGHT.txt'
copy_first '/usr/share/doc/openjdk-11-jre-headless/copyright'               'OpenJDK-11-COPYRIGHT.txt'
copy_first '/usr/share/common-licenses/Apache-2.0'                          'Apache-2.0.txt'
copy_first '/usr/share/common-licenses/GPL-2'                               'GPL-2.txt'
copy_first '/usr/share/common-licenses/LGPL-2.1'                            'LGPL-2.1.txt'
ls -la "${OUT}" | sed 's/^/  /'
