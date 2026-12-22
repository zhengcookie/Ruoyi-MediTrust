set -uo pipefail
P=/opt/meditrust
set -a; . $P/data/secrets/meditrust.env; set +a
q() { $P/runtime/mysql/mysql --defaults-file=$P/config/my.cnf -uroot -p"$DB_PASSWORD" meditrust -e "$1" 2>/dev/null; }
for t in med_hospital med_department appointments medical_record medical_record_version medical_record_evidence; do
  echo "=== $t ==="; q "DESC $t;" | cut -f1,2,3,5
done