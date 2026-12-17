-- ============================================================
-- #82 code-review S1 / P8：病历显式授权迁移到 sys_user_id 域（可重复执行、只加列不回删）
-- 依赖：upgrade_t2_medical_model.sql、upgrade_t10_identity_seam.sql、upgrade_t5_diagnosis_v2.sql
-- 说明：
--   1) medical_record_authorization 增加 patient_sys_user_id / doctor_sys_user_id / granted_by_sys_user_id
--   2) 用 medical_user_profile(info_id -> sys_user_id) 回填三列（含已撤销/过期行：历史授权关系用于医生端审计可见性）
--   3) 为 (doctor_sys_user_id, status) 增加索引，服务 selectActive / selectAuthorizedRecordIds / revoke
--   4) 验证：剩余未回填行数应为 0；仍为 NULL 的历史行说明 info 未绑定 sys_user，需人工对账后再依赖新判定。
-- 授权判定只读 sys 列（docs/medical-identity-baseline.md:34）；legacy patient_id/doctor_id/granted_by 保留作映射与展示。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- patient_sys_user_id
SET @has_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_authorization' AND COLUMN_NAME = 'patient_sys_user_id'
);
SET @ddl := IF(@has_col = 0,
    'ALTER TABLE `medical_record_authorization` ADD COLUMN `patient_sys_user_id` BIGINT NULL COMMENT ''患者 sys_user_id（授权判定主体，S1）'' AFTER `patient_id`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- doctor_sys_user_id
SET @has_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_authorization' AND COLUMN_NAME = 'doctor_sys_user_id'
);
SET @ddl := IF(@has_col = 0,
    'ALTER TABLE `medical_record_authorization` ADD COLUMN `doctor_sys_user_id` BIGINT NULL COMMENT ''被授权医生 sys_user_id（selectActive/revoke/列表一律按此列，S1）'' AFTER `doctor_id`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- granted_by_sys_user_id
SET @has_col := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_authorization' AND COLUMN_NAME = 'granted_by_sys_user_id'
);
SET @ddl := IF(@has_col = 0,
    'ALTER TABLE `medical_record_authorization` ADD COLUMN `granted_by_sys_user_id` BIGINT NULL COMMENT ''操作者 sys_user_id（S1）'' AFTER `granted_by`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：医生端按 sys_user_id 查生效授权
SET @has_idx := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_authorization' AND INDEX_NAME = 'idx_authorization_doctor_sys'
);
SET @ddl := IF(@has_idx = 0,
    'ALTER TABLE `medical_record_authorization` ADD INDEX `idx_authorization_doctor_sys` (`doctor_sys_user_id`, `status`)',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回填（幂等：只补 NULL；已由新代码写入的行带全三列，不会被覆盖）
UPDATE medical_record_authorization a
JOIN medical_user_profile p ON p.info_id = a.patient_id AND p.medical_role = 'patient'
SET a.patient_sys_user_id = p.sys_user_id
WHERE a.patient_sys_user_id IS NULL;

UPDATE medical_record_authorization a
JOIN medical_user_profile p ON p.info_id = a.doctor_id AND p.medical_role = 'doctor'
SET a.doctor_sys_user_id = p.sys_user_id
WHERE a.doctor_sys_user_id IS NULL;

UPDATE medical_record_authorization a
JOIN medical_user_profile p ON p.info_id = a.granted_by AND p.medical_role = 'patient'
SET a.granted_by_sys_user_id = p.sys_user_id
WHERE a.granted_by_sys_user_id IS NULL;

-- 验证（只读）
SHOW COLUMNS FROM medical_record_authorization LIKE '%sys_user_id';
SHOW INDEX FROM medical_record_authorization WHERE Key_name = 'idx_authorization_doctor_sys';
SELECT COUNT(*) AS total_rows,
       SUM(patient_sys_user_id IS NULL) AS missing_patient_sys,
       SUM(doctor_sys_user_id IS NULL) AS missing_doctor_sys,
       SUM(granted_by_sys_user_id IS NULL) AS missing_granted_by_sys
FROM medical_record_authorization;
SELECT a.id, a.record_id, a.doctor_id, a.status
FROM medical_record_authorization a
WHERE a.doctor_sys_user_id IS NULL OR a.patient_sys_user_id IS NULL
ORDER BY a.id;
