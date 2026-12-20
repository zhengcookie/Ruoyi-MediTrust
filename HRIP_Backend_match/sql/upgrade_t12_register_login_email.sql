-- ============================================================
-- #82 长邮箱注册（固定关联冻结）修复：加宽 sys_user.user_name 至 VARCHAR(50)
-- 依赖：upgrade_t1_identity.sql（sys_user 基础表）
-- 说明：
--   1) MedicalIdentityServiceImpl.findOrCreateSysUser 以邮箱作为 sys_user.user_name；31-50 字符合法邮箱的 user_name/email 长度均为 50 以内。
--   2) 本脚本只加宽，不缩小已有更大列；已 >= 50 的库重复执行不执行 DDL。
--   3) 不改任何数据、不回填、不删列；NOT NULL 与列注释保持原样，字符集/排序规则沿用表/列现有定义。
--   4) 适用于已有 meditrust 库；脚本执行后 SELECT 验证 CHARACTER_MAXIMUM_LENGTH=50。
-- 用法：mysql --default-character-set=utf8mb4 -uroot -p -D meditrust < upgrade_t12_register_login_email.sql
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

SET @user_name_len := (
    SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'user_name'
);
SET @ddl := IF(@user_name_len IS NOT NULL AND @user_name_len < 50,
    'ALTER TABLE `sys_user` MODIFY COLUMN `user_name` VARCHAR(50) NOT NULL COMMENT ''用户账号''',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 验证（只读）：结果为 VARCHAR(50) NOT NULL、COMMENT=用户账号、字符集/排序规则与表默认一致
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, CHARACTER_SET_NAME, COLLATION_NAME, COLUMN_COMMENT, CHARACTER_MAXIMUM_LENGTH
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'user_name';
SHOW COLUMNS FROM sys_user LIKE 'user_name';
