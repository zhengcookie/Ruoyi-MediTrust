-- ============================================================
-- T04 / Issue #122：历史病历版本签署公钥快照回填（纯 SQL，可重复执行）
-- 依赖：已执行 upgrade_t14_record_pubkey_snapshot.sql（medical_record_version.signer_pub_key 已存在）
-- 策略（严格，只信本版本自己的已确认存证）：
--   1. 只处理 signer_pub_key 为 NULL/空白的版本，已固化的一律不动；
--   2. 只认同一 (record_id, version_no) 下 status=EVIDENCED、真实 tx（0x + 64 hex）、真实合约地址、
--      signer_pub_key 非空的存证行，并且该存证的 content_hash 与 doctor_signature 必须与该版本行完全一致；
--   3. 该版本存在真实回执存证但哈希/签名与本地不一致（冲突）时，整版不回填；可确认的存证公钥不唯一时也不回填；
--   4. 计划按版本行主键 v.id 生成（不是按 record_id+version_no）：同一 (record_id, version_no) 若有重复版本行，
--      只有哈希与签名都对该条存证的版本行能拿到公钥，其他重复行视为冲突、保持 NULL，绝不借用兄弟行的存证；
--   5. 回填不了的版本如实保持 NULL（未固化），绝不读取/复制医生档案里的最新公钥；
--   6. 脚本末尾输出本次回填数、已固化/未固化版本总数，以及未固化原因分布。
-- ============================================================

SET NAMES utf8mb4;
USE meditrust;

-- 1) 生成本次回填计划：只收「未固化 + 本地哈希/签名齐全 + 已确认存证一一对应 + 公钥唯一」的版本
DROP TABLE IF EXISTS tmp_t14_pubkey_backfill_plan;
CREATE TEMPORARY TABLE tmp_t14_pubkey_backfill_plan AS
SELECT v.id AS version_id, MIN(TRIM(e.signer_pub_key)) AS signer_pub_key
FROM medical_record_version v
JOIN medical_record_evidence e
  ON e.record_id = v.record_id AND e.version_no = v.version_no
 AND e.status = 'EVIDENCED'
 AND REGEXP_LIKE(e.tx_hash, '^0x[0-9a-fA-F]{64}$')
 AND e.tx_hash <> 'demo-local-seed-not-onchain'
 AND e.contract_address IS NOT NULL AND TRIM(e.contract_address) <> ''
 AND e.contract_address <> 'demo-local-seed'
 AND e.signer_pub_key IS NOT NULL AND TRIM(e.signer_pub_key) <> ''
 AND e.content_hash = v.content_hash
 AND e.doctor_signature = v.doctor_signature
WHERE (v.signer_pub_key IS NULL OR TRIM(v.signer_pub_key) = '')
  AND v.content_hash IS NOT NULL AND TRIM(v.content_hash) <> ''
  AND v.doctor_signature IS NOT NULL AND TRIM(v.doctor_signature) <> ''
  AND NOT EXISTS (
      SELECT 1 FROM medical_record_evidence conflict
      WHERE conflict.record_id = v.record_id AND conflict.version_no = v.version_no
        AND conflict.status = 'EVIDENCED'
        AND REGEXP_LIKE(conflict.tx_hash, '^0x[0-9a-fA-F]{64}$')
        AND conflict.tx_hash <> 'demo-local-seed-not-onchain'
        AND conflict.contract_address IS NOT NULL AND TRIM(conflict.contract_address) <> ''
        AND conflict.contract_address <> 'demo-local-seed'
        AND (conflict.content_hash IS NULL OR conflict.content_hash <> v.content_hash
             OR conflict.doctor_signature IS NULL OR conflict.doctor_signature <> v.doctor_signature)
  )
GROUP BY v.id
HAVING COUNT(DISTINCT TRIM(e.signer_pub_key)) = 1;

-- 2) 只把计划里的公钥写入尚未固化的版本；已固化的行不会被覆盖。
--    计划按版本行主键一条一行；UPDATE 只引用一次临时表（MySQL 临时表同一语句不能重复打开，ERROR 1137）。
UPDATE medical_record_version v
SET signer_pub_key = (SELECT p.signer_pub_key FROM tmp_t14_pubkey_backfill_plan p WHERE p.version_id = v.id)
WHERE v.signer_pub_key IS NULL OR TRIM(v.signer_pub_key) = '';

-- 3) 回填统计：本次回填 / 已固化 / 未固化 / 总版本数
SELECT
    (SELECT COUNT(*) FROM tmp_t14_pubkey_backfill_plan) AS backfilled_this_run,
    COUNT(*) AS total_versions,
    COALESCE(SUM(CASE WHEN v.signer_pub_key IS NOT NULL AND TRIM(v.signer_pub_key) <> '' THEN 1 ELSE 0 END), 0) AS fixed_versions,
    COALESCE(SUM(CASE WHEN v.signer_pub_key IS NULL OR TRIM(v.signer_pub_key) = '' THEN 1 ELSE 0 END), 0) AS unfixed_versions
FROM medical_record_version v;

-- 4) 未固化版本的如实原因统计（不会把「未确定」伪装成已固化）
SELECT t.reason AS unfixed_reason, COUNT(*) AS version_count
FROM (
    SELECT CASE
        WHEN v.content_hash IS NULL OR TRIM(v.content_hash) = '' THEN 'MISSING_LOCAL_HASH'
        WHEN v.doctor_signature IS NULL OR TRIM(v.doctor_signature) = '' THEN 'MISSING_LOCAL_SIGNATURE'
        WHEN EXISTS (
            SELECT 1 FROM medical_record_evidence e
            WHERE e.record_id = v.record_id AND e.version_no = v.version_no
              AND e.status = 'EVIDENCED'
              AND REGEXP_LIKE(e.tx_hash, '^0x[0-9a-fA-F]{64}$')
              AND e.tx_hash <> 'demo-local-seed-not-onchain'
              AND e.contract_address IS NOT NULL AND TRIM(e.contract_address) <> ''
              AND e.contract_address <> 'demo-local-seed'
              AND (e.content_hash IS NULL OR e.content_hash <> v.content_hash
                   OR e.doctor_signature IS NULL OR e.doctor_signature <> v.doctor_signature)
        ) THEN 'CONFLICTING_EVIDENCE'
        WHEN (
            SELECT COUNT(DISTINCT TRIM(e.signer_pub_key)) FROM medical_record_evidence e
            WHERE e.record_id = v.record_id AND e.version_no = v.version_no
              AND e.status = 'EVIDENCED'
              AND REGEXP_LIKE(e.tx_hash, '^0x[0-9a-fA-F]{64}$')
              AND e.tx_hash <> 'demo-local-seed-not-onchain'
              AND e.contract_address IS NOT NULL AND TRIM(e.contract_address) <> ''
              AND e.contract_address <> 'demo-local-seed'
              AND e.signer_pub_key IS NOT NULL AND TRIM(e.signer_pub_key) <> ''
              AND e.content_hash = v.content_hash AND e.doctor_signature = v.doctor_signature
        ) > 1 THEN 'AMBIGUOUS_PUBLIC_KEY'
        ELSE 'NO_CONFIRMED_EVIDENCE_OR_PUBLIC_KEY'
    END AS reason
    FROM medical_record_version v
    WHERE v.signer_pub_key IS NULL OR TRIM(v.signer_pub_key) = ''
) t
GROUP BY t.reason
ORDER BY t.reason;

DROP TABLE IF EXISTS tmp_t14_pubkey_backfill_plan;
