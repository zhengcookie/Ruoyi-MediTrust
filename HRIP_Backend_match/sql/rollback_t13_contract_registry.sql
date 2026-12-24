-- ============================================================
-- T02 / Issue #120 回滚脚本：回退 upgrade_t13_contract_registry.sql
-- 注意：回滚会删除合约登记表、历史锚定留痕表及 medical_record_evidence 新增的 8 个列；
--       原列 tx_hash / contract_address 等及其数据完全保留，不动历史原值。
--       生产回滚前请先备份（mysqldump）这两张新表与 medical_record_evidence。
-- 幂等：可重复执行不报错。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'anchor_contract_id');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `anchor_contract_id`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'anchor_contract_address');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `anchor_contract_address`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'group_id');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `group_id`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'chain_tx_status');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `chain_tx_status`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'pending_tx_hash');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `pending_tx_hash`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'retry_count');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `retry_count`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'next_retry_at');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `next_retry_at`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'fail_code');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `fail_code`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

DROP TABLE IF EXISTS medical_record_anchor_history;
DROP TABLE IF EXISTS medical_contract_registry;

SELECT COUNT(*) AS remaining_registry_tables FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('medical_contract_registry', 'medical_record_anchor_history');
