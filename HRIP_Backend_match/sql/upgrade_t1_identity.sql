-- =============================================================================
-- MediTrust 升级 阶段 T1：身份与访问地基（issue #15 / T1）
-- 幂等脚本：可重复执行。MySQL 8.0。
--   1. 新增医疗身份档案表 medical_user_profile（sys_user 与医疗/链上身份的绑定）
--   2. 新增医疗角色 sys_role：patient / doctor
--   3. medical_record / appointments 保持不变（T2 才做稳定 ID 与状态字段）
-- =============================================================================

-- 强制客户端/连接字符集，避免 Windows 下 mysql 客户端按 GBK 读取本文件导致中文乱码
SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1. 医疗身份档案
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS medical_user_profile (
  sys_user_id          BIGINT       NOT NULL COMMENT '认证主体：sys_user.user_id',
  info_id              BIGINT       NULL     COMMENT '医疗业务账号：info.id（当前与链上 userId 同源）',
  medical_role         VARCHAR(16)  NOT NULL COMMENT '医疗角色：patient / doctor / admin',
  chain_user_id        BIGINT       NULL     COMMENT '链上用户 ID（注册时由合约分配）',
  chain_address        VARCHAR(128) NULL     COMMENT '链上账户地址（只读展示）',
  real_name            VARCHAR(64)  NOT NULL COMMENT '真实姓名快照，用于与历史 name 字段对齐',
  status               CHAR(1)      NOT NULL DEFAULT '0' COMMENT '0正常 1停用',
  sign_pub_key         TEXT         NULL     COMMENT '医生签名公钥（T3 使用）',
  sign_priv_key_cipher TEXT         NULL     COMMENT '医生签名私钥密文（T3 使用，AES-GCM）',
  create_time          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (sys_user_id),
  UNIQUE KEY uk_med_profile_info (info_id),
  KEY idx_med_profile_chain (chain_user_id),
  KEY idx_med_profile_role (medical_role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='医疗身份档案：认证主体与医疗/链上身份的绑定';

-- ---------------------------------------------------------------------------
-- 2. 医疗角色（沿用 RuoYi sys_role，避免第二套角色体系）
-- ---------------------------------------------------------------------------
INSERT INTO sys_role (role_name, role_key, role_sort, data_scope, menu_check_strictly,
                      dept_check_strictly, status, del_flag, create_by, create_time, remark)
SELECT '患者', 'patient', 3, '1', 1, 1, '0', '0', 'admin', NOW(), '医疗角色：患者'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_key = 'patient');

INSERT INTO sys_role (role_name, role_key, role_sort, data_scope, menu_check_strictly,
                      dept_check_strictly, status, del_flag, create_by, create_time, remark)
SELECT '医生', 'doctor', 4, '1', 1, 1, '0', '0', 'admin', NOW(), '医疗角色：医生'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_key = 'doctor');

-- ---------------------------------------------------------------------------
-- 3. 幂等加列工具（后续阶段 T2/T3 复用）
-- ---------------------------------------------------------------------------
DROP PROCEDURE IF EXISTS med_add_column_if_missing;
DELIMITER $$
CREATE PROCEDURE med_add_column_if_missing(
  IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_definition TEXT)
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_column
  ) THEN
    SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
    PREPARE stmt FROM @ddl;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
  END IF;
END$$
DELIMITER ;
