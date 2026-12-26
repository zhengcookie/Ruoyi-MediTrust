-- ============================================================
-- T08 / Issue #126：存证对账新增「首次发送时间 first_sent_at」与「可重试 retryable」
-- 依赖：已执行 upgrade_t3_record_evidence.sql、upgrade_t13_contract_registry.sql
-- 说明：
--   1. 幂等增量：列已存在时退化为 DO 0，可重复执行；
--   2. 只新增可空列，不改写历史存证行。历史 PENDING 行 first_sent_at 为 NULL 时，
--      对账任务首次观察会在该时刻起算一个 grace 宽限期（只查链、不重发），宽限期满且链上仍无
--      有效存证/回执后，才按与普通 PENDING 行相同的退避策略自动重试（最多 3 次，之后转人工）；
--      历史行 retryable 为 NULL 时，对账任务按当前状态推导默认语义。
--   3. pending_tx_hash / retry_count / next_retry_at / fail_code 已由 t13 提供，本脚本不重复添加。
--   4. 回滚脚本：sql/rollback_t16_evidence_reconcile.sql（会删除这两个列，执行前请先备份）。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'first_sent_at');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `first_sent_at` DATETIME NULL COMMENT ''首次发送时间（#126）：确认宽限期与重试退避的起点''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'retryable');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `retryable` TINYINT(1) NULL COMMENT ''是否可重试（#126）：1 待对账/可重试，0 不可重试或已确认''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SHOW COLUMNS FROM medical_record_evidence LIKE 'first_sent_at';
SHOW COLUMNS FROM medical_record_evidence LIKE 'retryable';
