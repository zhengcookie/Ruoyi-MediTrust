-- =====================================================================
-- T10 身份缝迁移（issue #61 / ADR-0004）：认证主体归位到 sys_user
-- 幂等脚本，可重复执行。MySQL 8.0。
--
-- 做什么：
--   1) medical_user_profile 增列 chain_identity_name / legacy_login_name（+ 唯一索引）
--   2) appointments / medical_record 增列 patient_sys_user_id / doctor_sys_user_id（规范归属）
--   3) 按 medical_user_profile.info_id ↔ sys_user_id 的**受控映射**回填新列
--      —— 绝不按姓名匹配 GUID，姓名只作展示快照
--   4) legacy_login_name 从 info.name 回填，只回填「无重名、不与 user_name 冲突」的账号
--   5) 末尾对账 SELECT：全部 0 才算迁移完成
--
-- 执行：
--   mysql --default-character-set=utf8mb4 -uroot -p -D meditrust < upgrade_t10_identity_seam.sql
-- 前置检查清单：docs/medical-identity-baseline.md 第 5 节
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------
-- 0. 幂等 ALTER 工具
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS med_add_column_if_missing;
DELIMITER $$
CREATE PROCEDURE med_add_column_if_missing(IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_definition VARCHAR(255))
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

DROP PROCEDURE IF EXISTS med_add_index_if_missing;
DELIMITER $$
CREATE PROCEDURE med_add_index_if_missing(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_columns VARCHAR(255))
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = p_table AND index_name = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD INDEX `', p_index, '` (', p_columns, ')');
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

DROP PROCEDURE IF EXISTS med_add_unique_if_missing;
DELIMITER $$
CREATE PROCEDURE med_add_unique_if_missing(IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_columns VARCHAR(255))
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = p_table AND index_name = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD UNIQUE INDEX `', p_index, '` (', p_columns, ')');
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

-- ---------------------------------------------------------------------
-- 1. 身份档案：链上身份名快照 + 历史登录别名
-- ---------------------------------------------------------------------
CALL med_add_column_if_missing('medical_user_profile', 'chain_identity_name',
     'VARCHAR(64) NULL COMMENT ''链上身份名快照（审计用，不参与授权）''');

CALL med_add_column_if_missing('medical_user_profile', 'legacy_login_name',
     'VARCHAR(30) NULL COMMENT ''历史登录别名：由 info.name 受控回填，仅用于认证阶段定位 sys_user，不参与授权''');

CALL med_add_unique_if_missing('medical_user_profile', 'uk_med_profile_legacy_login', '`legacy_login_name`');

-- ---------------------------------------------------------------------
-- 2. 规范归属列：资源归属指向 sys_user.user_id
--    （patient_id / doctor_id 保留为历史 info.id 映射，不删、不改语义）
-- ---------------------------------------------------------------------
CALL med_add_column_if_missing('appointments', 'patient_sys_user_id',
     'BIGINT NULL COMMENT ''患者 sys_user.user_id（规范归属）''');
CALL med_add_column_if_missing('appointments', 'doctor_sys_user_id',
     'BIGINT NULL COMMENT ''医生 sys_user.user_id（规范归属）''');
CALL med_add_index_if_missing('appointments', 'idx_appointment_patient_sys_user', '`patient_sys_user_id`');
CALL med_add_index_if_missing('appointments', 'idx_appointment_doctor_sys_user', '`doctor_sys_user_id`');

CALL med_add_column_if_missing('medical_record', 'patient_sys_user_id',
     'BIGINT NULL COMMENT ''患者 sys_user.user_id（规范归属）''');
CALL med_add_column_if_missing('medical_record', 'doctor_sys_user_id',
     'BIGINT NULL COMMENT ''医生 sys_user.user_id（规范归属）''');
CALL med_add_index_if_missing('medical_record', 'idx_record_patient_sys_user', '`patient_sys_user_id`');
CALL med_add_index_if_missing('medical_record', 'idx_record_doctor_sys_user', '`doctor_sys_user_id`');

-- ---------------------------------------------------------------------
-- 3. 受控回填：只走 medical_user_profile.info_id ↔ sys_user_id 映射
--    role 断言写进 JOIN 条件：患者列只吃 patient 档案，医生列只吃 doctor 档案。
-- ---------------------------------------------------------------------
UPDATE appointments a
JOIN medical_user_profile p ON p.info_id = a.patient_id AND p.medical_role = 'patient'
SET a.patient_sys_user_id = p.sys_user_id
WHERE a.patient_sys_user_id IS NULL AND a.patient_id IS NOT NULL;

UPDATE appointments a
JOIN medical_user_profile p ON p.info_id = a.doctor_id AND p.medical_role = 'doctor'
SET a.doctor_sys_user_id = p.sys_user_id
WHERE a.doctor_sys_user_id IS NULL AND a.doctor_id IS NOT NULL;

UPDATE medical_record r
JOIN medical_user_profile p ON p.info_id = r.patient_id AND p.medical_role = 'patient'
SET r.patient_sys_user_id = p.sys_user_id
WHERE r.patient_sys_user_id IS NULL AND r.patient_id IS NOT NULL;

UPDATE medical_record r
JOIN medical_user_profile p ON p.info_id = r.doctor_id AND p.medical_role = 'doctor'
SET r.doctor_sys_user_id = p.sys_user_id
WHERE r.doctor_sys_user_id IS NULL AND r.doctor_id IS NOT NULL;

-- ---------------------------------------------------------------------
-- 4. legacy_login_name 受控回填（只做认证定位，不作授权依据）
--    条件：info.name 非空、长度 <= sys_user.user_name 上限 30、
--          在「已绑定档案」的账号里唯一、且不与任何 sys_user.user_name 冲突。
--    不满足就留 NULL —— 该账号仍可用 user_name 登录，只是不能用历史别名。
-- ---------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS tmp_legacy_login_candidate;
CREATE TEMPORARY TABLE tmp_legacy_login_candidate (
    sys_user_id       BIGINT       NOT NULL PRIMARY KEY,
    legacy_login_name VARCHAR(30)  NOT NULL
);

INSERT INTO tmp_legacy_login_candidate (sys_user_id, legacy_login_name)
SELECT p.sys_user_id, i.name
FROM medical_user_profile p
JOIN info i ON i.id = p.info_id
JOIN (
    SELECT i2.name AS n
    FROM medical_user_profile p2
    JOIN info i2 ON i2.id = p2.info_id
    WHERE i2.name IS NOT NULL AND i2.name <> ''
    GROUP BY i2.name
    HAVING COUNT(*) = 1
) u ON u.n = i.name
WHERE i.name IS NOT NULL
  AND i.name <> ''
  AND CHAR_LENGTH(i.name) <= 30;

-- 与 sys_user.user_name 冲突的别名一律丢弃（user_name 才是认证真值）
DELETE t FROM tmp_legacy_login_candidate t
JOIN sys_user su ON LOWER(su.user_name) = LOWER(t.legacy_login_name);

UPDATE medical_user_profile p
JOIN tmp_legacy_login_candidate t ON t.sys_user_id = p.sys_user_id
SET p.legacy_login_name = t.legacy_login_name
WHERE p.legacy_login_name IS NULL;

DROP TEMPORARY TABLE IF EXISTS tmp_legacy_login_candidate;

-- 链上身份名快照：当前 chain_user_id 与 info.id 同源，用 info.name 补齐（可空，审计用）
UPDATE medical_user_profile p
JOIN info i ON i.id = p.info_id
SET p.chain_identity_name = i.name
WHERE p.chain_identity_name IS NULL AND i.name IS NOT NULL AND i.name <> '';

-- ---------------------------------------------------------------------
-- 5. 对账 SELECT：全部应为 0，否则先排查再切入口
-- ---------------------------------------------------------------------
SELECT 'appointments.patient_sys_user_id 未映射' AS item, COUNT(*) AS cnt
  FROM appointments WHERE patient_id IS NOT NULL AND patient_sys_user_id IS NULL
UNION ALL
SELECT 'appointments.doctor_sys_user_id 未映射', COUNT(*)
  FROM appointments WHERE doctor_id IS NOT NULL AND doctor_sys_user_id IS NULL
UNION ALL
SELECT 'medical_record.patient_sys_user_id 未映射', COUNT(*)
  FROM medical_record WHERE patient_id IS NOT NULL AND patient_sys_user_id IS NULL
UNION ALL
SELECT 'medical_record.doctor_sys_user_id 未映射', COUNT(*)
  FROM medical_record WHERE doctor_id IS NOT NULL AND doctor_sys_user_id IS NULL
UNION ALL
SELECT 'medical_user_profile 无 legacy_login_name（可接受，但有则更好）', COUNT(*)
  FROM medical_user_profile WHERE legacy_login_name IS NULL
UNION ALL
SELECT 'medical_user_profile.info_id 悬空', COUNT(*)
  FROM medical_user_profile p LEFT JOIN info i ON i.id = p.info_id WHERE i.id IS NULL;

DROP PROCEDURE IF EXISTS med_add_column_if_missing;
DROP PROCEDURE IF EXISTS med_add_index_if_missing;
DROP PROCEDURE IF EXISTS med_add_unique_if_missing;
