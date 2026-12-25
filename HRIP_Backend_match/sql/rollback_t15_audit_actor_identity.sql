-- ============================================================
-- T07 / Issue #125 回滚脚本：回退 upgrade_t15_audit_actor_identity.sql
-- 注意：回滚会删除 medical_audit_log.actor_sys_user_id（含 #125 起写入的操作者身份），
--       不改动审计动作、主体脱敏名、资源、结果与时间等原有审计证据；生产回滚前请先 mysqldump 备份。
--       回滚后 H3 的医生本人 RECORD_WRITE 匹配列不存在，须同时回退到旧版 mapper/代码。
-- 幂等：可重复执行不报错。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_audit_log' AND COLUMN_NAME = 'actor_sys_user_id');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE `medical_audit_log` DROP COLUMN `actor_sys_user_id`', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT COUNT(*) AS remaining_audit_actor_identity_columns FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_audit_log' AND COLUMN_NAME = 'actor_sys_user_id';
