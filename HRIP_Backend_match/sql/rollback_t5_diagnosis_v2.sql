-- ============================================================
-- #85 rollback: 结构化诊断 + canonical v2 字段/字典回退
-- 说明：可重复执行；回退后旧 v1 数据仍可验真（v1 字段未改）。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @has_template_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record' AND COLUMN_NAME = 'template_version'
);
SET @ddl := IF(@has_template_version > 0,
    'ALTER TABLE `medical_record` DROP COLUMN `template_version`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_diagnoses := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record' AND COLUMN_NAME = 'diagnoses'
);
SET @ddl := IF(@has_diagnoses > 0,
    'ALTER TABLE `medical_record` DROP COLUMN `diagnoses`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_canonical_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'canonical_version'
);
SET @ddl := IF(@has_canonical_version > 0,
    'ALTER TABLE `medical_record_version` DROP COLUMN `canonical_version`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_version_template_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'template_version'
);
SET @ddl := IF(@has_version_template_version > 0,
    'ALTER TABLE `medical_record_version` DROP COLUMN `template_version`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DELETE FROM sys_dict_data WHERE dict_type = 'med_diagnosis';
DELETE FROM sys_dict_type WHERE dict_type = 'med_diagnosis';

SHOW COLUMNS FROM medical_record LIKE 'diagnoses';
SHOW COLUMNS FROM medical_record LIKE 'template_version';
SHOW COLUMNS FROM medical_record_version LIKE 'canonical_version';
SHOW COLUMNS FROM medical_record_version LIKE 'template_version';
SELECT COUNT(*) AS med_diagnosis_type_count FROM sys_dict_type WHERE dict_type = 'med_diagnosis';
