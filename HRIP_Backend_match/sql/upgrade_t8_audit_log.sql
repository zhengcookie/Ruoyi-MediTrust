-- ============================================================
-- T8 审计日志可查询：结构化落库表 medical_audit_log
-- 依赖：无（独立表）
-- 说明：可重复执行；只存「谁 / 什么角色 / 哪个动作 / 哪类资源 / 结果」，
--       不存病历正文、明文密码、验证码。actor 在应用层写入前已脱敏。
-- 取舍：选结构化落库而非独立滚动日志文件 —— 容器里日志会随滚动丢失，
--       且无法按动作 / 时间 / 操作者做条件检索与分页。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

CREATE TABLE IF NOT EXISTS `medical_audit_log` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '审计日志ID',
    `action` VARCHAR(64) NOT NULL COMMENT '动作：LOGIN/PASSWORD_RESET/PASSWORD_UPGRADED/SENSITIVE_VIEW/ADMIN_WRITE/ACCESS_DENIED',
    `actor` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '操作者（脱敏后的姓名，如「王*」）',
    `role` VARCHAR(32) DEFAULT NULL COMMENT '操作者角色：patient/doctor/admin',
    `resource` VARCHAR(128) DEFAULT NULL COMMENT '资源标识，例如 record:12 / hospital:3；不含业务正文',
    `operation` VARCHAR(64) DEFAULT NULL COMMENT '管理写操作的具体动作，例如 UPDATE_HOSPITAL',
    `result` VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/FAILURE',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    PRIMARY KEY (`id`),
    KEY `idx_audit_action_time` (`action`, `created_at`),
    KEY `idx_audit_actor_time` (`actor`, `created_at`),
    KEY `idx_audit_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='医疗安全审计日志（T8，可查询）';

-- 对账：列结构与当前行数（可重复执行，便于部署后核对）
SHOW COLUMNS FROM `medical_audit_log`;
SELECT COUNT(*) AS audit_log_rows FROM `medical_audit_log`;
