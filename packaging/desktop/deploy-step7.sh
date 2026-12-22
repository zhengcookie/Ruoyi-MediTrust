set -uo pipefail
P=/opt/meditrust
set -a; . $P/data/secrets/meditrust.env; set +a
q() { $P/runtime/mysql/mysql --defaults-file=$P/config/my.cnf -uroot -p"$DB_PASSWORD" meditrust -N -B -e "$1" 2>/dev/null; }
echo "=== 业务表 ==="
q "SELECT table_name FROM information_schema.tables WHERE table_schema='meditrust' AND (table_name LIKE '%hospital%' OR table_name LIKE '%department%' OR table_name LIKE '%appointment%' OR table_name LIKE '%medical_record%') ORDER BY table_name;"
echo "=== 各表行数 ==="
for t in hospital department appointments medical_record medical_record_version medical_record_evidence med_hospital med_department; do
  c=$(q "SELECT COUNT(*) FROM $t;" 2>/dev/null) && echo "  $t = $c"
done
echo "=== 表结构关键列 ==="
for t in hospital department; do
  echo "--- $t ---"; q "DESC $t;"
done