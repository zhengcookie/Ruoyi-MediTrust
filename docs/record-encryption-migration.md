# 病历链下加密迁移与回滚（#86）

## 前提
- 先备份数据库（必须）。
- 配置独立密钥：`MEDITRUST_RECORD_KEY`（32 字节）或 `meditrust.record.key`。缺失密钥时读写病历字段 fail-closed。
- 密钥与 `meditrust.evidence.sign-master-key` 分离，不可复用。

## 迁移（幂等）
1. 停止写入或进入维护窗口（推荐）。
2. 开启迁移：`meditrust.record.migrate=true`（或等价环境配置）后启动一次应用。
3. `MedicalRecordEncryptionMigrator` 仅处理未加密值：
   - `medical_record.registration_info/past_medical_history/current_medical_history`：明文 -> `ENC:v1:<base64(iv+ciphertext+tag)>`
   - `medical_record.diagnoses`：明文 JSON 数组 -> 加密 JSON 字符串标量 `"ENC:v1:..."`
   - `medical_record_version.snapshot`：明文 JSON -> `ENC:v1:...`
4. 已加密值跳过；重复执行无副作用。
5. 迁移不修改：`content_hash`、`doctor_signature`、`evidence_status/tx_hash/evidence_time`、版本号/版本链。

## 迁移前后校验
- 抽样记录：解密后三段文本/diagnoses 与备份一致。
- 随机抽样已存证病历执行验真：`contentHash 匹配 && 医生签名通过 && 链上 hash 匹配` 仍通过。
- 校验 `medical_record_version` 历史快照可解密，且对应版本哈希/存证记录未变化。
- 确认数据库中敏感列不再出现明文（抽样 SQL/导出检查）。

## 回滚
- 代码回滚：回退到包含透明解密兼容逻辑的版本（本实现可读明文与 ENC:v1）。
- 数据回滚：使用迁移前备份恢复；如需原地回滚，需在安全环境用原密钥执行反向解密脚本（不在应用启动自动执行）。
- 任何密钥丢失/错误都不得降级为明文返回。
