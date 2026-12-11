-- =====================================================================
-- T2 统一核心医疗模型（幂等迁移脚本）
-- 目标：
--   1) appointments / medical_record 增加稳定 patient/doctor/hospital/department ID；
--   2) 增加本地状态与审计字段（status / version_no / content_hash / create_by / update_by / update_time）；
--   3) 新增 med_hospital / med_department 字典表；
--   4) 新增 medical_record_authorization（患者对单条病历的最小显式授权）；
--   5) 新增 medical_record_version（每次写操作留版本快照，供 T3 规范化哈希与签名使用）。
-- 执行：
--   mysql --default-character-set=utf8mb4 -uroot -p -D meditrust -e "source upgrade_t2_medical_model.sql"
-- 说明：
--   * 可重复执行；列/索引均通过存储过程判断后添加；
--   * 历史行按姓名快照回填 ID，回填只处理「姓名唯一」的账号，避免同名误绑；
--   * 旧病历没有版本记录，视为历史已完成（COMPLETED），不当作可编辑草稿。
-- =====================================================================

SET NAMES utf8mb4;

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

-- ---------------------------------------------------------------------
-- 1. 机构与科室字典（稳定 ID 的来源）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS med_hospital (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '医院ID',
    hospital_name VARCHAR(200) NOT NULL COMMENT '医院名称',
    hospital_code VARCHAR(64) DEFAULT NULL COMMENT '机构编码',
    status CHAR(1) NOT NULL DEFAULT '0' COMMENT '状态：0正常 1停用',
    sort_no INT NOT NULL DEFAULT 0 COMMENT '排序',
    create_by VARCHAR(64) DEFAULT '',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) DEFAULT '',
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_hospital_name (hospital_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='医院字典';

CREATE TABLE IF NOT EXISTS med_department (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '科室ID',
    hospital_id BIGINT NOT NULL COMMENT '所属医院ID',
    department_name VARCHAR(100) NOT NULL COMMENT '科室名称',
    department_code VARCHAR(64) DEFAULT NULL COMMENT '科室编码',
    status CHAR(1) NOT NULL DEFAULT '0' COMMENT '状态：0正常 1停用',
    sort_no INT NOT NULL DEFAULT 0 COMMENT '排序',
    create_by VARCHAR(64) DEFAULT '',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) DEFAULT '',
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_department (hospital_id, department_name),
    KEY idx_department_hospital (hospital_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='科室字典';

-- ---------------------------------------------------------------------
-- 2. appointments：稳定 ID + 状态 + 审计字段
-- ---------------------------------------------------------------------
CALL med_add_column_if_missing('appointments', 'patient_id', 'BIGINT NULL COMMENT ''患者 info.id''');
CALL med_add_column_if_missing('appointments', 'doctor_id', 'BIGINT NULL COMMENT ''医生 info.id''');
CALL med_add_column_if_missing('appointments', 'hospital_id', 'BIGINT NULL COMMENT ''医院 med_hospital.id''');
CALL med_add_column_if_missing('appointments', 'department_id', 'BIGINT NULL COMMENT ''科室 med_department.id''');
CALL med_add_column_if_missing('appointments', 'status', 'VARCHAR(20) NOT NULL DEFAULT ''SCHEDULED'' COMMENT ''SCHEDULED/COMPLETED/CANCELLED''');
CALL med_add_column_if_missing('appointments', 'create_by', 'VARCHAR(64) DEFAULT ''''');
CALL med_add_column_if_missing('appointments', 'update_by', 'VARCHAR(64) DEFAULT ''''');
CALL med_add_column_if_missing('appointments', 'update_time', 'DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP');
CALL med_add_index_if_missing('appointments', 'idx_appointment_patient_id', '`patient_id`');
CALL med_add_index_if_missing('appointments', 'idx_appointment_doctor_id', '`doctor_id`');
CALL med_add_index_if_missing('appointments', 'idx_appointment_status', '`status`');

-- ---------------------------------------------------------------------
-- 3. medical_record：稳定 ID + 状态/版本/哈希 + 审计字段
-- ---------------------------------------------------------------------
CALL med_add_column_if_missing('medical_record', 'patient_id', 'BIGINT NULL COMMENT ''患者 info.id''');
CALL med_add_column_if_missing('medical_record', 'doctor_id', 'BIGINT NULL COMMENT ''医生 info.id''');
CALL med_add_column_if_missing('medical_record', 'hospital_id', 'BIGINT NULL COMMENT ''医院 med_hospital.id''');
CALL med_add_column_if_missing('medical_record', 'department_id', 'BIGINT NULL COMMENT ''科室 med_department.id''');
CALL med_add_column_if_missing('medical_record', 'appointment_id', 'BIGINT NULL COMMENT ''来源预约 appointments.id''');
CALL med_add_column_if_missing('medical_record', 'status', 'VARCHAR(20) NOT NULL DEFAULT ''DRAFT'' COMMENT ''DRAFT/COMPLETED/SIGNED/EVIDENCED/VOID''');
CALL med_add_column_if_missing('medical_record', 'version_no', 'INT NOT NULL DEFAULT 1 COMMENT ''当前版本号''');
CALL med_add_column_if_missing('medical_record', 'content_hash', 'VARCHAR(64) DEFAULT NULL COMMENT ''规范化内容 SHA-256（T3）''');
CALL med_add_column_if_missing('medical_record', 'create_by', 'VARCHAR(64) DEFAULT ''''');
CALL med_add_column_if_missing('medical_record', 'update_by', 'VARCHAR(64) DEFAULT ''''');
CALL med_add_column_if_missing('medical_record', 'update_time', 'DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP');
CALL med_add_index_if_missing('medical_record', 'idx_record_patient_id', '`patient_id`');
CALL med_add_index_if_missing('medical_record', 'idx_record_doctor_id', '`doctor_id`');
CALL med_add_index_if_missing('medical_record', 'idx_record_appointment_id', '`appointment_id`');
CALL med_add_index_if_missing('medical_record', 'idx_record_status', '`status`');

-- ---------------------------------------------------------------------
-- 4. 记录授权（患者对指定医生的单条病历显式授权，3.1 最小授权）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS medical_record_authorization (
    id BIGINT NOT NULL AUTO_INCREMENT,
    record_id BIGINT NOT NULL COMMENT '病历ID',
    patient_id BIGINT NOT NULL COMMENT '授权人（患者 info.id）',
    doctor_id BIGINT NOT NULL COMMENT '被授权医生 info.id',
    granted_by BIGINT NOT NULL COMMENT '操作者 info.id',
    granted_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at DATETIME DEFAULT NULL COMMENT '到期时间，NULL 表示不过期',
    revoked_at DATETIME DEFAULT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED/EXPIRED',
    reason VARCHAR(255) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_record_doctor (record_id, doctor_id),
    KEY idx_authorization_doctor (doctor_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='病历显式授权';

-- ---------------------------------------------------------------------
-- 5. 病历版本快照（每次写入留痕，T3 在此基础上签名与上链）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS medical_record_version (
    id BIGINT NOT NULL AUTO_INCREMENT,
    record_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    change_type VARCHAR(20) NOT NULL DEFAULT 'UPDATE' COMMENT 'CREATE/UPDATE/COMPLETE/VOID',
    snapshot LONGTEXT COMMENT '规范化内容快照（JSON）',
    content_hash VARCHAR(64) DEFAULT NULL COMMENT '该版本规范化 SHA-256（T3）',
    created_by BIGINT DEFAULT NULL COMMENT '操作者 info.id',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_record_version (record_id, version_no),
    KEY idx_version_record (record_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='病历版本快照';

-- ---------------------------------------------------------------------
-- 6. 历史数据回填（只对「同名且同角色」唯一的账号回填，避免同名误绑）
--    user_type：1 患者 2 医生 3 管理员；不筛角色会把同名患者绑到医生账号。
-- ---------------------------------------------------------------------
UPDATE appointments a
JOIN (SELECT name, MIN(id) AS id FROM info WHERE user_type = 1 GROUP BY name HAVING COUNT(*) = 1) p
  ON a.patient_name = p.name
SET a.patient_id = p.id
WHERE a.patient_id IS NULL;

UPDATE appointments a
JOIN (SELECT name, MIN(id) AS id FROM info WHERE user_type = 2 GROUP BY name HAVING COUNT(*) = 1) d
  ON a.doctor_name = d.name
SET a.doctor_id = d.id
WHERE a.doctor_id IS NULL;

UPDATE medical_record r
JOIN (SELECT name, MIN(id) AS id FROM info WHERE user_type = 1 GROUP BY name HAVING COUNT(*) = 1) p
  ON r.patient_name = p.name
SET r.patient_id = p.id
WHERE r.patient_id IS NULL;

UPDATE medical_record r
JOIN (SELECT name, MIN(id) AS id FROM info WHERE user_type = 2 GROUP BY name HAVING COUNT(*) = 1) d
  ON r.doctor_name = d.name
SET r.doctor_id = d.id
WHERE r.doctor_id IS NULL;

-- 医院/科室字典从历史名称生成，再回填 ID
INSERT IGNORE INTO med_hospital (hospital_name)
SELECT DISTINCT hospital_name FROM appointments
WHERE hospital_name IS NOT NULL AND hospital_name <> '';

INSERT IGNORE INTO med_hospital (hospital_name)
SELECT DISTINCT hospital_name FROM medical_record
WHERE hospital_name IS NOT NULL AND hospital_name <> '';

INSERT IGNORE INTO med_department (hospital_id, department_name)
SELECT h.id, x.department
FROM (
    SELECT DISTINCT hospital_name, department FROM appointments
    WHERE hospital_name IS NOT NULL AND hospital_name <> '' AND department IS NOT NULL AND department <> ''
    UNION
    SELECT DISTINCT hospital_name, department FROM medical_record
    WHERE hospital_name IS NOT NULL AND hospital_name <> '' AND department IS NOT NULL AND department <> ''
) x
JOIN med_hospital h ON h.hospital_name = x.hospital_name;

UPDATE appointments a
JOIN med_hospital h ON h.hospital_name = a.hospital_name
SET a.hospital_id = h.id
WHERE a.hospital_id IS NULL AND a.hospital_name IS NOT NULL AND a.hospital_name <> '';

UPDATE appointments a
JOIN med_department d ON d.hospital_id = a.hospital_id AND d.department_name = a.department
SET a.department_id = d.id
WHERE a.department_id IS NULL AND a.department IS NOT NULL AND a.department <> '';

UPDATE medical_record r
JOIN med_hospital h ON h.hospital_name = r.hospital_name
SET r.hospital_id = h.id
WHERE r.hospital_id IS NULL AND r.hospital_name IS NOT NULL AND r.hospital_name <> '';

UPDATE medical_record r
JOIN med_department d ON d.hospital_id = r.hospital_id AND d.department_name = r.department
SET r.department_id = d.id
WHERE r.department_id IS NULL AND r.department IS NOT NULL AND r.department <> '';

-- 历史病历没有版本记录，按已完成处理（不回退成可编辑草稿）。
-- 幂等约束：服务层每次创建/修改都会写版本行，所以「无版本行的 DRAFT」只可能是迁移前遗留；
-- 再加 version_no = 1 限制，重跑时不会改写任何已进入版本流程的新草稿。
UPDATE medical_record r
LEFT JOIN medical_record_version v ON v.record_id = r.id
SET r.status = 'COMPLETED'
WHERE v.id IS NULL AND r.status = 'DRAFT' AND r.version_no = 1;

-- ---------------------------------------------------------------------
-- 7. 回填对账：仍未映射的行数（0 表示历史数据已全部对上稳定 ID）
-- ---------------------------------------------------------------------
SELECT 'appointments.patient_id 未映射' AS item, COUNT(*) AS cnt FROM appointments WHERE patient_id IS NULL
UNION ALL SELECT 'appointments.doctor_id 未映射', COUNT(*) FROM appointments WHERE doctor_id IS NULL
UNION ALL SELECT 'appointments.hospital_id 未映射', COUNT(*) FROM appointments WHERE hospital_id IS NULL
UNION ALL SELECT 'medical_record.patient_id 未映射', COUNT(*) FROM medical_record WHERE patient_id IS NULL
UNION ALL SELECT 'medical_record.doctor_id 未映射', COUNT(*) FROM medical_record WHERE doctor_id IS NULL
UNION ALL SELECT 'medical_record.hospital_id 未映射', COUNT(*) FROM medical_record WHERE hospital_id IS NULL;

DROP PROCEDURE IF EXISTS med_add_column_if_missing;
DROP PROCEDURE IF EXISTS med_add_index_if_missing;
