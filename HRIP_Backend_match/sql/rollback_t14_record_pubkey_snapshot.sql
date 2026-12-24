-- ============================================================
-- T04 / Issue #122 回滚脚本：回退 upgrade_t14_record_pubkey_snapshot.sql
-- 注意：回滚会删除 medical_record_version.signer_pub_key（含已固化/回填的公钥快照），
--       不改动版本快照正文、content_hash、doctor_signature 与任何存证数据；生产回滚前请先 mysqldump 备份。
-- 幂等：可重复执行不报错。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'signer_pub_key');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_version` DROP COLUMN `signer_pub_key`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT COUNT(*) AS remaining_pubkey_snapshot_columns FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'signer_pub_key';
