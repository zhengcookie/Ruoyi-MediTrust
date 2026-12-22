set -uo pipefail
echo "=== is-active ==="; systemctl is-active meditrust-backend; systemctl show -p ExecMainStatus --value meditrust-backend
echo "=== journal tail ==="; journalctl -u meditrust-backend -n 40 --no-pager | tail -40
echo "=== run dir ==="; ls -l /opt/meditrust/data/run/ 2>&1