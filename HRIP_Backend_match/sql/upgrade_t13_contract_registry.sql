-- ============================================================
-- T02 / Issue #120：合约登记表 + 历史锚定留痕表 + 存证锚定增量列 + V1 迁移
-- 依赖：已执行 upgrade_t3_record_evidence.sql（medical_record_evidence 已存在）
-- 说明：
--   1. 可重复执行不报错（information_schema 守卫 + PREPARE 会话级执行，避免 latin1 存储过程参数报错）；
--   2. 不删旧列、不改历史 tx_hash/contract_address 等原值，暂不增加 record_id + version_no 唯一约束；
--   3. 同一群组最多一条 ACTIVE_WRITE 由生成列唯一索引 uk_contract_active_write_group 在数据库层兜底；
--   4. V1 地址优先取会话变量 @v1_contract_address（可在执行脚本前 SET），未指定时取存量存证中出现最多的非 seed 合约地址；
--   5. 回滚脚本：sql/rollback_t13_contract_registry.sql（回滚会删除台账/留痕表和新增列，执行前请先备份）。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- 1) 合约登记表
CREATE TABLE IF NOT EXISTS medical_contract_registry (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    contract_name VARCHAR(128) NOT NULL DEFAULT 'MedicalEvidence' COMMENT '合约名称',
    contract_version VARCHAR(32) NOT NULL DEFAULT 'V1' COMMENT '合约版本标识（如 V1/V2）',
    contract_address VARCHAR(128) DEFAULT NULL COMMENT '合约地址',
    group_id INT NOT NULL DEFAULT 1 COMMENT 'FISCO 群组 ID',
    code_hash VARCHAR(128) DEFAULT NULL COMMENT '链上字节码哈希',
    deploy_tx_hash VARCHAR(128) DEFAULT NULL COMMENT '部署交易哈希',
    role VARCHAR(32) NOT NULL DEFAULT 'READ_ONLY' COMMENT '角色：ACTIVE_WRITE/READ_ONLY/PREPARING',
    remark VARCHAR(500) DEFAULT NULL COMMENT '备注',
    active_write_guard INT GENERATED ALWAYS AS (IF(`role` = 'ACTIVE_WRITE', group_id, NULL)) STORED COMMENT '同群组 ACTIVE_WRITE 唯一约束守卫列',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_contract_active_write_group (active_write_guard),
    UNIQUE KEY uk_contract_group_version_addr (group_id, contract_version, contract_address),
    KEY idx_contract_group_role (group_id, role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='存证合约登记表（T02）';

-- 2) 历史锚定留痕表（追加写，不改写历史行）
CREATE TABLE IF NOT EXISTS medical_record_anchor_history (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    record_id BIGINT NOT NULL COMMENT '病历ID',
    version_no INT NOT NULL COMMENT '病历版本号',
    evidence_id BIGINT DEFAULT NULL COMMENT '关联 medical_record_evidence.id',
    anchor_contract_id BIGINT DEFAULT NULL COMMENT '锚定合约ID（medical_contract_registry.id）',
    contract_address VARCHAR(128) DEFAULT NULL COMMENT '锚定合约地址',
    group_id INT NOT NULL DEFAULT 1 COMMENT '群组ID',
    tx_hash VARCHAR(128) DEFAULT NULL COMMENT '链上交易哈希',
    block_number VARCHAR(64) DEFAULT NULL COMMENT '区块高度',
    anchor_status VARCHAR(32) NOT NULL DEFAULT 'ANCHORED' COMMENT '该次锚定状态：ANCHORED/SUPERSEDED/INVALIDATED/RE_ANCHORED',
    operator_id BIGINT DEFAULT NULL COMMENT '操作人/触发来源用户ID',
    source VARCHAR(64) DEFAULT NULL COMMENT '触发来源（如 STORE/RECOVERY/MIGRATION/RE_ANCHOR）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_anchor_history_record (record_id, version_no),
    KEY idx_anchor_history_evidence (evidence_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='病历历史锚定留痕（T02）';

-- 3) medical_record_evidence 增量列（全部可空或带安全默认值）
SET @add_col_ddl := '';

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'anchor_contract_id');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `anchor_contract_id` BIGINT NULL COMMENT ''锚定合约ID（关联合约登记表）''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'anchor_contract_address');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `anchor_contract_address` VARCHAR(128) NULL COMMENT ''锚定合约地址（查询/验真按此地址寻址）''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'group_id');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `group_id` INT NOT NULL DEFAULT 1 COMMENT ''FISCO 群组 ID''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'chain_tx_status');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `chain_tx_status` VARCHAR(32) NULL COMMENT ''链上交易回执状态''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'pending_tx_hash');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `pending_tx_hash` VARCHAR(128) NULL COMMENT ''进行中交易哈希''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'retry_count');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `retry_count` INT NOT NULL DEFAULT 0 COMMENT ''重试次数''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'next_retry_at');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `next_retry_at` DATETIME NULL COMMENT ''下次可重试时间''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND COLUMN_NAME = 'fail_code');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE `medical_record_evidence` ADD COLUMN `fail_code` VARCHAR(64) NULL COMMENT ''最近失败码''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'medical_record_evidence' AND INDEX_NAME = 'idx_evidence_anchor_addr');
SET @ddl := IF(@has_idx = 0, 'ALTER TABLE `medical_record_evidence` ADD KEY `idx_evidence_anchor_addr` (`anchor_contract_address`)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4) 解析 V1 地址：优先使用外部传入的 @v1_contract_address，否则取存量证据中出现最多的非 seed 合约地址
SET @v1_contract_address := IF(@v1_contract_address IS NULL OR TRIM(@v1_contract_address) = '',
    (SELECT t.addr FROM (
        SELECT contract_address AS addr, COUNT(*) AS cnt, MAX(id) AS last_id
        FROM medical_record_evidence
        WHERE contract_address IS NOT NULL AND contract_address <> '' AND contract_address <> 'demo-local-seed'
        GROUP BY contract_address ORDER BY cnt DESC, last_id DESC LIMIT 1
    ) t),
    TRIM(@v1_contract_address)
);
SET @v1_group_id := 1;

-- 登记 V1：仅当群组内尚无 V1 记录时插入；若该群组已有 ACTIVE_WRITE 则降级为 READ_ONLY 以免冲突
INSERT INTO medical_contract_registry (contract_name, contract_version, contract_address, group_id, role, remark)
SELECT 'MedicalEvidence', 'V1', NULLIF(@v1_contract_address, ''), @v1_group_id,
       IF(EXISTS(SELECT 1 FROM medical_contract_registry WHERE group_id = @v1_group_id AND role = 'ACTIVE_WRITE'), 'READ_ONLY', 'ACTIVE_WRITE'),
       'T02 migration registered V1'
WHERE NOT EXISTS (
    SELECT 1 FROM medical_contract_registry WHERE group_id = @v1_group_id AND contract_version = 'V1'
);

SET @v1_id := (SELECT id FROM medical_contract_registry WHERE group_id = @v1_group_id AND contract_version = 'V1' ORDER BY id LIMIT 1);

-- 回填存量证据的锚定列（只填空值，不改写已记录的锚定地址与原 contract_address/tx_hash）
UPDATE medical_record_evidence
SET group_id = @v1_group_id
WHERE group_id IS NULL;

-- 锚定合约地址优先回填该行自己的真实上链地址（排除本地演示种子），仅缺失时回退配置的 V1 地址
UPDATE medical_record_evidence
SET anchor_contract_address = CASE
        WHEN contract_address IS NOT NULL AND contract_address <> '' AND contract_address <> 'demo-local-seed'
            THEN contract_address
        ELSE IF(@v1_contract_address IS NOT NULL AND @v1_contract_address <> '', @v1_contract_address, NULL)
    END
WHERE (anchor_contract_address IS NULL OR anchor_contract_address = '');

-- 将非 V1 的历史锚定合约地址登记为 READ_ONLY（幂等），保证 anchor_contract_id 指向真实锚定合约而非一律指向 V1
INSERT INTO medical_contract_registry (contract_name, contract_version, contract_address, group_id, role, remark)
SELECT DISTINCT 'MedicalEvidence', 'V1-LEGACY', e.anchor_contract_address, COALESCE(e.group_id, @v1_group_id), 'READ_ONLY', '#118 migration registered historical anchor address'
FROM medical_record_evidence e
LEFT JOIN medical_contract_registry r
  ON LOWER(r.contract_address) = LOWER(e.anchor_contract_address)
 AND r.group_id = COALESCE(e.group_id, @v1_group_id)
WHERE e.anchor_contract_address IS NOT NULL AND e.anchor_contract_address <> ''
  AND (@v1_contract_address IS NULL OR LOWER(e.anchor_contract_address) <> LOWER(@v1_contract_address))
  AND r.id IS NULL;

UPDATE medical_record_evidence e
SET anchor_contract_id = COALESCE(
    (SELECT r.id FROM medical_contract_registry r
     WHERE LOWER(r.contract_address) = LOWER(e.anchor_contract_address)
       AND r.group_id = COALESCE(e.group_id, @v1_group_id)
     ORDER BY r.id LIMIT 1),
    @v1_id)
WHERE anchor_contract_id IS NULL;

-- 为已上链存量记录补初始锚定留痕（按 evidence_id + anchor_contract_id 去重，幂等）
INSERT INTO medical_record_anchor_history
    (record_id, version_no, evidence_id, anchor_contract_id, contract_address, group_id, tx_hash, block_number, anchor_status, operator_id, source)
SELECT e.record_id, e.version_no, e.id, e.anchor_contract_id, e.anchor_contract_address, COALESCE(e.group_id, 1), e.tx_hash, e.block_number, 'ANCHORED', e.operator_id, 'MIGRATION'
FROM medical_record_evidence e
WHERE e.status = 'EVIDENCED'
  AND e.tx_hash IS NOT NULL AND e.tx_hash <> '' AND e.tx_hash <> 'demo-local-seed-not-onchain'
  AND NOT EXISTS (
      SELECT 1 FROM medical_record_anchor_history h
      WHERE h.evidence_id = e.id AND (h.anchor_contract_id <=> e.anchor_contract_id)
  );

-- 5) 只读校验输出
SELECT group_id, role, COUNT(*) AS cnt FROM medical_contract_registry GROUP BY group_id, role;
SELECT id, contract_name, contract_version, contract_address, group_id, role FROM medical_contract_registry ORDER BY id;
SELECT COUNT(*) AS total_rows,
       SUM(CASE WHEN group_id = @v1_group_id THEN 1 ELSE 0 END) AS group_backfilled,
       SUM(CASE WHEN anchor_contract_address IS NOT NULL OR @v1_contract_address IS NULL OR @v1_contract_address = '' THEN 1 ELSE 0 END) AS anchor_addr_backfilled
FROM medical_record_evidence;
