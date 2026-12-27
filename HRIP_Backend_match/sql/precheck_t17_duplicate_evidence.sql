-- ============================================================
-- T09 / Issue #127：历史已存证重复版本预检（只读诊断脚本，绝不修改或删除任何数据）
--
-- 用途：上线严格验真与唯一写入切换前，先由管理员在只读会话执行本脚本，找出
--   medical_record_evidence 中同一 (record_id, version_no) 存在多行的重复记录，
--   以及所有重复行的明细清单（含 id、锚定合约、tx_hash、状态、创建/更新时间）。
-- 注意：
--   1. 本脚本不建表、不加唯一约束、不 UPDATE / DELETE 任何行；
--   2. 因查询结果集可能有多个（段一汇总、段二明细），请用 mysql 客户端直接执行查看。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- 段一：按 (record_id, version_no) 汇总重复组（HAVING COUNT(*) > 1）
SELECT
    e.record_id,
    e.version_no,
    COUNT(*) AS duplicate_count,
    GROUP_CONCAT(e.id ORDER BY e.id SEPARATOR ',') AS evidence_ids,
    GROUP_CONCAT(DISTINCT e.status ORDER BY e.status SEPARATOR ',') AS statuses,
    MIN(e.created_at) AS first_created_at,
    MAX(e.updated_at) AS last_updated_at
FROM medical_record_evidence e
GROUP BY e.record_id, e.version_no
HAVING COUNT(*) > 1
ORDER BY duplicate_count DESC, e.record_id ASC, e.version_no ASC;

-- 段二：列出上述重复组里的每一条证据行明细，便于人工逐条核对锚定合约与交易哈希
SELECT
    e.id,
    e.record_id,
    e.version_no,
    e.status,
    e.tx_hash,
    e.block_number,
    COALESCE(NULLIF(e.anchor_contract_address, ''), NULLIF(e.contract_address, '')) AS anchor_address,
    e.group_id,
    e.content_hash,
    e.created_at,
    e.updated_at
FROM medical_record_evidence e
INNER JOIN (
    SELECT record_id, version_no
    FROM medical_record_evidence
    GROUP BY record_id, version_no
    HAVING COUNT(*) > 1
) dup ON dup.record_id = e.record_id AND dup.version_no = e.version_no
ORDER BY e.record_id ASC, e.version_no ASC, e.id ASC;
