-- ============================================================
-- T04 / Issue #122：病历版本表新增「签署时固化的医生签名公钥快照」列
-- 依赖：已执行 upgrade_t2_medical_model.sql / upgrade_t3_record_evidence.sql / upgrade_t5_diagnosis_v2.sql
-- 说明：
--   1. 幂等增量：列已存在时退化为 DO 0，可重复执行；
--   2. 只新增可空列，不改写历史版本、签名或存证数据。升级后历史版本的 signer_pub_key 为 NULL（未固化），
--      绝不拿医生档案里的最新公钥冒充；请接着执行 backfill_t14_record_pubkey_snapshot.sql 按存证回填并查看统计；
--   3. 回滚脚本：sql/rollback_t14_record_pubkey_snapshot.sql（会删除该列，执行前请先备份）。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'signer_pub_key');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_version` ADD COLUMN `signer_pub_key` TEXT NULL COMMENT ''签署时固化的医生签名公钥快照（#122）；历史无法确认时保持 NULL（未固化），验签不回退最新档案公钥''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT COUNT(*) AS total_versions,
       COALESCE(SUM(CASE WHEN signer_pub_key IS NOT NULL AND TRIM(signer_pub_key) <> '' THEN 1 ELSE 0 END), 0) AS fixed_versions,
       COALESCE(SUM(CASE WHEN signer_pub_key IS NULL OR TRIM(signer_pub_key) = '' THEN 1 ELSE 0 END), 0) AS unfixed_versions
FROM medical_record_version;
SHOW COLUMNS FROM medical_record_version LIKE 'signer_pub_key';
