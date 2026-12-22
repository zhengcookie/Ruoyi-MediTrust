set -uo pipefail
C=/root/fisco-console/console
ls $C/contracts/solidity | head
echo "=== 放入合约 ==="
cp -f /mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalEvidence.sol $C/contracts/solidity/
cp -f /mnt/d/RUOYI_medical_trust/Ruoyi-MediTrust/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalPlatform.sol $C/contracts/solidity/
ls -l $C/contracts/solidity/
echo "=== java ==="
/opt/meditrust/runtime/jre/bin/java -version 2>&1 | head -3
echo "=== console 连链自检 ==="
cd $C
export JAVA_HOME=/opt/meditrust/runtime/jre
export PATH=$JAVA_HOME/bin:$PATH
timeout 180 bash console.sh getBlockNumber 2>&1 | tail -20