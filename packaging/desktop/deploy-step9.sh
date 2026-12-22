cat /opt/meditrust/data/fisco/deployment.json
echo "--- evidence rows ---"
set -a; . /opt/meditrust/data/secrets/meditrust.env; set +a
/opt/meditrust/runtime/mysql/mysql --defaults-file=/opt/meditrust/config/my.cnf -uroot -p"$DB_PASSWORD" meditrust -e "select record_id,version_no,contract_address,status,fail_reason from medical_record_evidence;" 2>/dev/null
echo "--- yml evidence addr ---"
grep -n "evidence" /opt/meditrust/app/application-desktop.yml