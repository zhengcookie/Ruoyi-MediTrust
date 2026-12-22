#!/bin/sh
echo "=== systemd ==="
systemctl is-system-running 2>&1 || true
echo "=== net ==="
curl -s -o /dev/null -w "github=%{http_code}\n" --max-time 25 https://github.com || echo "curl failed"
echo "=== apt policy check ==="
grep -rh "^deb " /etc/apt/sources.list /etc/apt/sources.list.d/ 2>/dev/null | head -5 || true
