set -uo pipefail
P=/opt/meditrust; C=/root/fisco-console/console
export JAVA_HOME=$P/runtime/jre; export PATH=$JAVA_HOME/bin:$PATH
ADDR=0x8e0f97dde3b795b44422cb1540de07115e56967e
uid() { ( cd $C && timeout 180 bash console.sh call MedicalPlatform $ADDR getUserId "\"$1\"" 2>&1 | sed -n 's/Return values:*(\([0-9]*\)).*/\1/p' | tail -1 ); }
for n in 系统管理员 李医生 张小明; do echo "$n = $(uid "$n")"; done
echo "=== getUserId(admin) 兜底可读性 ==="
( cd $C && timeout 180 bash console.sh call MedicalPlatform $ADDR getUserId '"admin"' 2>&1 | sed -n 's/Return values:*(\([0-9]*\)).*/\1/p' )