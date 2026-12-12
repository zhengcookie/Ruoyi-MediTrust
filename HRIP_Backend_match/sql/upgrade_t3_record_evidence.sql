-- ============================================================
-- T3 记录可信与可验证：存证表 + 版本签名字段 + 幂等约束
-- 依赖：已执行 upgrade_t2_medical_model.sql（medical_record/medical_record_version 已存在）
-- 说明：可重复执行；不写明文私钥，不写业务密钥。
-- 注：早期版本用存储过程接收 DDL 文本，客户端字符集为 latin1 时会报
--     ERROR 1366 Incorrect string value ... for column 'p_ddl'（中文注释写不进去）。
--     这里改成会话级 PREPARE，不再把 DDL 当参数传递。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- T3：版本快照补充医生签名（内容哈希已在 T2 预留）
SET @has_doctor_signature := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'medical_record_version'
      AND COLUMN_NAME = 'doctor_signature'
);
SET @ddl := IF(@has_doctor_signature = 0,
    'ALTER TABLE `medical_record_version` ADD COLUMN `doctor_signature` TEXT NULL COMMENT ''责任医生对 content_hash 的签名（T3）'' AFTER `content_hash`',
    'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- T3：存证记录表（链上回执 + 本地验真材料；幂等键 record_id+version_no+content_hash）
CREATE TABLE IF NOT EXISTS medical_record_evidence (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '存证记录ID',
    record_id BIGINT NOT NULL COMMENT '病历ID',
    version_no INT NOT NULL COMMENT '病历版本号',
    content_hash VARCHAR(64) NOT NULL COMMENT '规范化内容 SHA-256',
    doctor_signature TEXT NULL COMMENT '医生签名（Base64）',
    signer_pub_key TEXT NULL COMMENT '医生签名公钥（Base64）',
    tx_hash VARCHAR(128) DEFAULT NULL COMMENT '链上交易哈希',
    block_number VARCHAR(64) DEFAULT NULL COMMENT '区块号',
    contract_address VARCHAR(128) DEFAULT NULL COMMENT 'Evidence 合约地址',
    evidence_time BIGINT DEFAULT NULL COMMENT '链上/回执时间（秒）',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/EVIDENCED/FAILED',
    fail_reason VARCHAR(500) DEFAULT NULL COMMENT '失败原因（可重试）',
    operator_id BIGINT DEFAULT NULL COMMENT '发起存证的医生 info_id',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_record_version_hash (record_id, version_no, content_hash),
    KEY idx_evidence_record (record_id),
    KEY idx_evidence_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='病历上链存证记录（T3，幂等）';

-- 验证
SHOW COLUMNS FROM medical_record_version LIKE 'doctor_signature';
SHOW COLUMNS FROM medical_record_evidence;
