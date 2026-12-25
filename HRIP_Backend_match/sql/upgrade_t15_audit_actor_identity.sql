-- ============================================================
-- T07 / Issue #125：审计日志新增「操作者认证主体 sys_user_id」列
-- 依赖：已执行 upgrade_t8_audit_log.sql
-- 说明：
--   1. 幂等增量：列已存在时退化为 DO 0，可重复执行；
--   2. 只新增可空 BIGINT 列，不改写历史审计行；历史行的 actor_sys_user_id 为 NULL，
--      医生本人可见性只按该列匹配 RECORD_WRITE(SIGN/EVIDENCE)，历史行不会被误认成「本人」。
--      不为历史行按脱敏姓名猜身份：同名同姓的脱敏姓名会碰撞（maskName 只保留首字符）。
--   3. 回滚脚本：sql/rollback_t15_audit_actor_identity.sql（会删除该列，执行前请先备份）。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_audit_log' AND COLUMN_NAME = 'actor_sys_user_id');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_audit_log` ADD COLUMN `actor_sys_user_id` BIGINT NULL COMMENT ''操作者认证主体 sys_user.user_id（#125）；仅用于按登录主体匹配本人审计可见性，永不回显；旧审计行 NULL''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT COUNT(*) AS total_audit_logs,
       COALESCE(SUM(CASE WHEN actor_sys_user_id IS NOT NULL THEN 1 ELSE 0 END), 0) AS identified_audit_logs,
       COALESCE(SUM(CASE WHEN actor_sys_user_id IS NULL THEN 1 ELSE 0 END), 0) AS legacy_unidentified_audit_logs
FROM medical_audit_log;
SHOW COLUMNS FROM medical_audit_log LIKE 'actor_sys_user_id';
