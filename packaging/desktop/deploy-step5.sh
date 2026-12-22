set -uo pipefail
P=/opt/meditrust; C=/root/fisco-console/console
export JAVA_HOME=$P/runtime/jre; export PATH=$JAVA_HOME/bin:$PATH
ADDR=0x8e0f97dde3b795b44422cb1540de07115e56967e
echo "=== getUserId 原始输出 ==="
( cd $C && timeout 180 bash console.sh call MedicalPlatform $ADDR getUserId '"系统管理员"' 2>&1 | cat -A | head -20 )
echo
echo "=== getUserId 李医生 ==="
( cd $C && timeout 180 bash console.sh call MedicalPlatform $ADDR getUserId '"李医生"' 2>&1 | tail -8 )
echo
echo "=== medical_user_profile 结构 ==="
set -a; . $P/data/secrets/meditrust.env; set +a
$P/runtime/mysql/mysql --defaults-file=$P/config/my.cnf -uroot -p"$DB_PASSWORD" meditrust -e "DESC medical_user_profile;" 2>/dev/null
echo "=== 现有行 ==="
$P/runtime/mysql/mysql --defaults-file=$P/config/my.cnf -uroot -p"$DB_PASSWORD" meditrust -e "SELECT * FROM medical_user_profile;" 2>/dev/null