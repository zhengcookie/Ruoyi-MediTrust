-- ============================================================
-- T3 回滚：删除存证表与版本签名字段
-- 警告：会丢弃已上链的本地存证索引（链上数据不受影响，但本地无法再对应查询）。
-- 仅在确认要彻底回退 T3 时执行。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

DROP TABLE IF EXISTS medical_record_evidence;

SET @has_doctor_signature := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'medical_record_version'
      AND COLUMN_NAME = 'doctor_signature'
);
SET @ddl := IF(@has_doctor_signature = 1,
    'ALTER TABLE `medical_record_version` DROP COLUMN `doctor_signature`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
