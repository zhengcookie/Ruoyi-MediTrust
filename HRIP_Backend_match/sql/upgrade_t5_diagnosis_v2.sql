-- ============================================================
-- #85 结构化诊断 + canonical v2：增量迁移（可重复执行）
-- 依赖：已执行 upgrade_t2_medical_model.sql / upgrade_t3_record_evidence.sql
-- 说明：
-- 1) medical_record 新增 diagnoses/template_version（旧行保持 NULL，不回填、不重算哈希/不重签）
-- 2) medical_record_version 新增 canonical_version 默认 1（旧版本行保持 v1）
-- 3) 预置 med_diagnosis 字典（小规模 ICD-10 子集，可重复执行）
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- medical_record.diagnoses
SET @has_diagnoses := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record' AND COLUMN_NAME = 'diagnoses'
);
SET @ddl := IF(@has_diagnoses = 0,
    'ALTER TABLE `medical_record` ADD COLUMN `diagnoses` JSON NULL COMMENT ''结构化诊断列表（#85，v2；旧行为NULL）'' AFTER `current_medical_history`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- medical_record.template_version
SET @has_template_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record' AND COLUMN_NAME = 'template_version'
);
SET @ddl := IF(@has_template_version = 0,
    'ALTER TABLE `medical_record` ADD COLUMN `template_version` VARCHAR(64) NULL COMMENT ''病历模板版本（#85，outpatient-v1；旧行为NULL）'' AFTER `diagnoses`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- medical_record_version.canonical_version（旧行默认 1）
SET @has_canonical_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'canonical_version'
);
SET @ddl := IF(@has_canonical_version = 0,
    'ALTER TABLE `medical_record_version` ADD COLUMN `canonical_version` TINYINT NULL DEFAULT 1 COMMENT ''canonical/hash 快照版本：1=v1旧口径 2=v2诊断'' AFTER `doctor_signature`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 兜底：历史 NULL 版本行按 v1 解释（不触碰 content_hash/snapshot）
UPDATE medical_record_version SET canonical_version = 1 WHERE canonical_version IS NULL;

-- P10：canonical_version 收敛为 INT NOT NULL DEFAULT 1（代码按 int 读取；NULL 不再合法）。
-- 新库上方 ADD 后也会走到这里统一形状；已执行过旧版 t5 的库重复执行即自动修正。
SET @canonical_shape_ok := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'canonical_version'
      AND DATA_TYPE = 'int' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = '1'
);
SET @ddl := IF(@canonical_shape_ok = 0,
    'ALTER TABLE `medical_record_version` MODIFY COLUMN `canonical_version` INT NOT NULL DEFAULT 1 COMMENT ''canonical/hash 快照版本：1=v1旧口径 2=v2诊断''',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P2：版本行记录该快照的模板版本（v2 固定 outpatient-v1；旧 v1 行保持 NULL，不回填、不重算哈希）
SET @has_version_template_version := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_version' AND COLUMN_NAME = 'template_version'
);
SET @ddl := IF(@has_version_template_version = 0,
    'ALTER TABLE `medical_record_version` ADD COLUMN `template_version` VARCHAR(64) NULL COMMENT ''该版本快照的模板版本（P2；v2 固定 outpatient-v1，旧 v1 行为 NULL）'' AFTER `canonical_version`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- med_diagnosis 字典（小规模 ICD-10 子集；可重复执行）
INSERT INTO sys_dict_type (dict_name, dict_type, status, create_by, remark, create_time)
SELECT '门诊诊断(ICD-10子集)', 'med_diagnosis', '0', 'admin', '#85 结构化诊断字典（可选编码）', NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type = 'med_diagnosis');

INSERT INTO sys_dict_data (dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, status, create_by, remark, create_time)
SELECT v.dict_sort, v.dict_label, v.dict_value, 'med_diagnosis', '', '', v.is_default, '0', 'admin', '#85 seed', NOW()
FROM (
    SELECT 1 AS dict_sort, '急性上呼吸道感染' AS dict_label, 'J06.9' AS dict_value, 'N' AS is_default
    UNION ALL SELECT 2, '急性支气管炎', 'J20.9', 'N'
    UNION ALL SELECT 3, '肺炎', 'J18.9', 'N'
    UNION ALL SELECT 4, '高血压病', 'I10', 'N'
    UNION ALL SELECT 5, '2型糖尿病', 'E11.9', 'N'
    UNION ALL SELECT 6, '冠状动脉粥样硬化性心脏病', 'I25.1', 'N'
    UNION ALL SELECT 7, '胃炎', 'K29.7', 'N'
    UNION ALL SELECT 8, '急性胃肠炎', 'K52.9', 'N'
    UNION ALL SELECT 9, '偏头痛', 'G43.9', 'N'
    UNION ALL SELECT 10, '腰痛', 'M54.5', 'N'
    UNION ALL SELECT 11, '过敏性鼻炎', 'J30.4', 'N'
    UNION ALL SELECT 12, '脂肪肝', 'K76.0', 'N'
    UNION ALL SELECT 13, '甲状腺功能减退症', 'E03.9', 'N'
    UNION ALL SELECT 14, '尿路感染', 'N39.0', 'N'
    UNION ALL SELECT 15, '皮炎', 'L30.9', 'N'
) v
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data d
    WHERE d.dict_type = 'med_diagnosis' AND d.dict_value = v.dict_value
);

-- 验证
SHOW COLUMNS FROM medical_record LIKE 'diagnoses';
SHOW COLUMNS FROM medical_record LIKE 'template_version';
SHOW COLUMNS FROM medical_record_version LIKE 'canonical_version';
SHOW COLUMNS FROM medical_record_version LIKE 'template_version';
SELECT dict_type, dict_label, dict_value FROM sys_dict_data WHERE dict_type = 'med_diagnosis' ORDER BY dict_sort;
