-- ============================================================
-- T08 / Issue #126 回滚脚本：回退 upgrade_t16_evidence_reconcile.sql
-- 说明：幂等；只删除 #126 新增的两列，不碰历史回执/锚定/重试计数列。执行前请先备份。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'first_sent_at');
SET @ddl := IF(@has_col > 0, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `first_sent_at`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'retryable');
SET @ddl := IF(@has_col > 0, 'ALTER TABLE `medical_record_evidence` DROP COLUMN `retryable`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SHOW COLUMNS FROM medical_record_evidence LIKE 'first_sent_at';
SHOW COLUMNS FROM medical_record_evidence LIKE 'retryable';
