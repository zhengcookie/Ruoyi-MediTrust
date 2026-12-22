set -uo pipefail
C=/root/fisco-console/console; cd $C
export JAVA_HOME=/opt/meditrust/runtime/jre; export PATH=$JAVA_HOME/bin:$PATH
echo "=== deploy MedicalEvidence ==="
timeout 300 bash console.sh deploy MedicalEvidence 2>&1 | tail -30
echo
echo "=== deploy MedicalPlatform ==="
timeout 300 bash console.sh deploy MedicalPlatform 2>&1 | tail -30