# 签名与病历主密钥：备份、保管与轮换 Runbook（#88）

> 对应 spec #82 / 实施票 #88。覆盖两套平台托管主密钥的备份、保管责任、丢失/泄露后果，以及离线轮换与重加密步骤。
> 关联文档：[`record-encryption-migration.md`](record-encryption-migration.md)（#86 明文→ENC:v1 迁移）、
> [`fixes/secrets-management.md`](fixes/secrets-management.md)（仓库历史泄露的 FISCO 证书/DB/JWT 密钥处置）、
> [`adr/0003-chain-minimal-data.md`](adr/0003-chain-minimal-data.md)（链上仅最小存证数据）。
>
> **本文件与配套测试不含任何真实密钥；所有密钥均以环境变量/配置占位符表示，测试只用明显的假密钥。**

## 1. 范围与两条明确不做

平台托管两套互相独立的主密钥：

| 密钥 | 环境变量 / 配置项 | 用途 | 保护的数据 | 静态存储位置 |
| --- | --- | --- | --- | --- |
| 签名主密钥 | `MEDTRUST_SIGN_MASTER_KEY` / `meditrust.evidence.sign-master-key` | 加解密医生 EC 签名私钥（AES-256-GCM 包裹） | 医生签名私钥密文 | `medical_user_profile.sign_priv_key_cipher`（公钥 `sign_pub_key`，主键 `sys_user_id`） |
| 病历主密钥 | `MEDITRUST_RECORD_KEY` / `meditrust.record.key` | 病历链下字段 ENC:v1 加解密 | 三段病历文本、diagnoses、版本快照 | `medical_record.registration_info/past_medical_history/current_medical_history/diagnoses`、`medical_record_version.snapshot` |

**本期明确不做：**

1. **不做自动在线轮换。** 当前 ENC:v1 病历密文与 `sign_priv_key_cipher` 私钥密文都**不携带密钥版本号**，系统同一时刻只解析一把激活主密钥，不支持用新旧两把密钥在线双解/灰度。轮换是**离线、维护窗口内、一次性**的全表 re-wrap / re-encrypt（见第 5～7 节）。
2. **不做用户自持密钥（BYOK）。** 本期为平台托管模式：平台负责医生签名私钥密文与病历密文的主密钥备份/轮换；研究结论为本期不引入用户自持密钥。Runbook 与演示不出现相关入口或承诺。

> 签名私钥密文格式为 `base64(iv(12) + ciphertext + tag)`（`DoctorSignatureService`，**无** `ENC:v1:` 前缀）；
> 病历字段密文格式为 `ENC:v1:base64(iv(12) + ciphertext + tag)`（`MedicalRecordCryptoService`）。两者不要混用。

## 2. 备份与保管责任

### 2.1 生成

- 每套密钥独立生成，推荐 32 字节高熵：`openssl rand -hex 32`（64 个 hex 字符）。也接受 32 字节原文或 32 字节 base64（服务端 `normalizeKey` 三种格式都识别）。
- 两套密钥**绝不相同、不复用**于其他环境（dev/test/prod 分离），也不复用 FISCO 节点/账户密钥或 DB/JWT 密钥。

### 2.2 备份（密钥与数据库分开存放）

- 生产与每个演示环境各自一套；密钥备份**不能和数据库备份/密文放在同一处**——否则库、密文、密钥同时泄露等于明文泄露。
- 至少两份独立副本：离线密码柜 / 密封信封 / 托管 KMS。记录**密钥指纹、启用日期、保管人**，不要记录密钥本身。
- `application.yml` 只保留 `${ENV:}` 占位（如 `meditrust.evidence.sign-master-key=${MEDITRUST_SIGN_MASTER_KEY:}`、`meditrust.record.key=${MEDITRUST_RECORD_KEY:}`），不写默认值、不入 git、不进镜像、不进工单/聊天/日志。
- 历史上已进入公开仓库的 FISCO 证书与账户私钥属于另一类问题，见 [`fixes/secrets-management.md`](fixes/secrets-management.md)：移出仓库不等于失效，根本处置是轮换证书/账户密钥。

### 2.3 责任分工

- **密钥保管人（运维）**：持有激活密钥、负责注入环境变量、维护轮换窗口与操作记录。
- **备份持有人（负责人/不同人）**：持有离线备份副本；与日常保管人分离，形成交接与双人复核。
- 人员变动或交接时登记；最小化能接触密钥的人数。演示/开发只用假密钥与全虚构数据（与 #89 诚实演示口径一致）。

## 3. 丢失与泄露后果（诚实告知）

系统在缺密钥、错密钥或密文损坏时一律 **fail-closed，不返回明文**（`MedicalRecordCryptoService.decrypt` 抛 `IllegalStateException("病历字段解密失败：密钥错误或密文损坏")`；`DoctorSignatureService` 解密/验签返回失败或 `false`）。

- **签名主密钥丢失**：`medical_user_profile.sign_priv_key_cipher` 无法解密 → 托管模式下无法为新病历签署、无法用托管私钥重新签名。**已上链证据的验真不受影响**：验真用的是医生公钥 `sign_pub_key` + contentHash + 链上证据，不依赖签名主密钥。恢复优先用离线备份还原主密钥；若备份也丢失，托管私钥不可恢复，需走医生密钥重新签发/重新注册流程（历史公钥与历史签名的验真记录仍在，但新签名需新密钥对并重新存证）。在确认新密钥可用前，**不要删除或覆盖旧私钥密文**。
- **病历主密钥丢失**：所有 ENC:v1 病历字段永久不可解密；数据库备份 + 密钥备份是唯一恢复途径。`content_hash`、医生签名、链上存证与版本链不受影响，但链下正文不可读。
- **密钥疑似泄露**：按第 6/7 节尽快轮换。签名主密钥泄露需 re-wrap 全部医生私钥密文；病历主密钥泄露需重加密全部病历字段。评估泄露时间窗内的数据暴露并按合规要求通知；轮换窗口外的旧密文仍受旧密钥保护。

## 4. 轮换总原则与通用前置

**为什么是离线维护窗口**：密文不带密钥版本号，在线服务同一时刻只用一把激活密钥，无法判断一条密文由哪版主密钥保护，也不支持新旧密钥在线双解。因此轮换设计为**停写后的一次性离线 re-wrap / re-encrypt**，而不是后台自动在线轮换。

任何一套密钥轮换前都必须完成：

1. **完整备份并抽检可恢复**：数据库逻辑备份 + 受影响表/列备份（见第 6、7 节 SQL），并在临时库验证备份可还原。
2. **新密钥离线生成并已安全备份**（第 2 节）；确认旧密钥可用（能解包/解密现有数据）。
3. **进入维护窗口 / 停应用或置维护页**，确保轮换期间无签署、存证、病历写入。
4. 通过**环境变量**提供旧/新密钥，不要放在命令行参数（会进入进程列表与 shell 历史）或写进配置文件/日志。离线轮换工具约定读取旧密钥 `..._OLD` 与当前新密钥（见下）；`_OLD` 仅离线工具使用，**在线应用不读取旧密钥**。
5. 明确回滚路径：恢复备份 + 切回旧密钥环境变量 + 旧镜像/配置；任何一步校验失败立即回滚，不做“降级返回明文”。

> 自动化边界（如实说明）：仓库提供经过测试的密码学原语（第 6、7 节方法签名）与离线干跑测试 `KeyRotationDryRunTest`（第 8 节）。**未提供已在真实 MySQL/FISCO 环境验证的一键在线轮换端点**；生产批量 re-wrap/re-encrypt 由运维在维护窗口用一次性离线 Runner/脚本（调用这些原语）执行，且**必须先在备份还原的预发/临时库干跑**。这是本期“不做自动在线轮换”的刻意取舍，不是遗漏。

## 5. （预留）轮换顺序建议

两套密钥相互独立，可分别轮换；若同窗口轮换，建议先病历主密钥、后签名主密钥，或分两个窗口以便定位问题。两者都**不改变明文、EC 密钥对/公钥、contentHash、doctor_signature、存证/授权状态与版本链**，只改变静态密文被哪一版主密钥保护。

## 6. 签名主密钥轮换：医生私钥 re-wrap

**影响范围**：`medical_user_profile` 表所有非空 `sign_priv_key_cipher`；`sign_pub_key`、`sys_user_id` 及其它列不变。

**原理**：对每个医生行，用旧签名主密钥解包 EC 私钥，再用新签名主密钥重新 AES-GCM 包裹，UPDATE 回同一列。EC secp256r1 密钥对与公钥不变，因此历史签名与存证验真继续通过。

原语（`DoctorSignatureService`，均显式接收主密钥）：

```java
// 旧主密钥解包 -> EC 私钥
PrivateKey pk = sig.decryptPrivateKey(oldCipher, oldMasterKey);
// 新主密钥重新包裹 -> 新密文（base64(iv+ct+tag)，无 ENC:v1 前缀）
String newCipher = sig.encryptPrivateKey(pk, newMasterKey);
// 轮换后签署 / 验真（公钥不变）
String sig64 = sig.sign(contentHash, newCipher, newMasterKey);
boolean ok   = sig.verify(contentHash, sig64, signPubKeyBase64);
```

**离线步骤**：

1. 备份：
   ```sql
   CREATE TABLE medical_user_profile_bak_yyyymmdd AS
     SELECT sys_user_id, sign_pub_key, sign_priv_key_cipher FROM medical_user_profile;
   -- 或 mysqldump 整表：mysqldump <db> medical_user_profile > backup_sign_yyyymmdd.sql
   ```
2. 停后端（无签署/登录/存证写入）。
3. 环境变量提供旧/新主密钥：`MEDITRUST_SIGN_MASTER_KEY_OLD=<旧>`、`MEDITRUST_SIGN_MASTER_KEY=<新>`（新密钥同时是应用重启后的激活密钥）。
4. 离线 Runner/脚本扫描 `medical_user_profile` 所有 `sign_priv_key_cipher IS NOT NULL` 的行：
   - 用旧主密钥 `decryptPrivateKey`；旧密钥解不开时，尝试用新主密钥解——若新密钥可解说明该行已轮换（跳过，支持中断后重跑）；两把密钥都解不开则**中止并报错**（fail-closed，不更新该行）。
   - 解包成功则 `encryptPrivateKey(pk, newMaster)` 得新密文，按 `sys_user_id` 批量 UPDATE；记录 总数/已轮换/已跳过/失败 计数；任一行失败整体回滚（事务），不提交半成品。
5. **校验**：用新主密钥启动后端；抽查医生登录、签署新病历、公钥验签、历史存证验真三条件（contentHash 匹配、签名可验、链上证据存在）通过；旧签名仍可验（公钥未变）。
6. **回滚**：停应用，用第 1 步备份恢复 `sign_priv_key_cipher`（或切回旧主密钥环境变量与旧密文/旧镜像），用旧密钥启动确认；轮换成功并稳定一个回滚窗口后，再按保管策略归档/销毁旧主密钥（不要立即删除）。

## 7. 病历主密钥轮换：ENC:v1 重加密

**前提**：先完成 #86 明文→ENC:v1 迁移（见 [`record-encryption-migration.md`](record-encryption-migration.md)）。仍为明文的行不属于“密钥轮换”，应先按该文档迁移到 ENC:v1（当前激活密钥）后再轮换；轮换工具遇到非 ENC:v1 值应跳过并计数，不把“首次加密”和“换密钥重加密”混在一步。

**影响范围**：

- `medical_record`：`registration_info`、`past_medical_history`、`current_medical_history`（普通 ENC:v1 token）、`diagnoses`（**JSON 字符串标量** `"ENC:v1:..."`，含外层引号）。
- `medical_record_version`：`snapshot`（ENC:v1 token）。
- 不改 `content_hash`、`doctor_signature`、存证状态/tx_hash/evidence_time、版本号/版本链。

**原理**：旧病历密钥解密得到明文，再用新病历密钥重新加密。`diagnoses` 列要先去掉 JSON 标量外层引号取内层 token，轮换后再包回引号（与 `MedicalDiagnosisListTypeHandler` / `MedicalRecordEncryptionMigrator` 的存储形状一致）。

原语（`MedicalRecordCryptoService`，显式密钥重载；1-arg 版本用当前激活密钥）：

```java
String plain   = crypto.decrypt(oldToken, oldRecordKey);   // 旧密钥解
String newToken = crypto.encrypt(plain, newRecordKey);      // 新密钥重加密
// diagnoses 列：raw 形如 "ENC:v1:..."（JSON 字符串标量）
String token   = JSON.parseObject(rawDiagnosesColumn, String.class); // 去引号
String json    = crypto.decrypt(token, oldRecordKey);
String newRaw  = JSON.toJSONString(crypto.encrypt(json, newRecordKey)); // 包回标量
```

**离线步骤**：

1. 备份受影响表：
   ```sql
   CREATE TABLE medical_record_bak_yyyymmdd AS
     SELECT id, registration_info, past_medical_history, current_medical_history, diagnoses, content_hash, doctor_signature FROM medical_record;
   CREATE TABLE medical_record_version_bak_yyyymmdd AS
     SELECT id, snapshot, content_hash FROM medical_record_version;
   -- 或 mysqldump medical_record medical_record_version
   ```
2. 停后端 / 维护窗口（无病历写入与迁移在跑）。
3. 环境变量提供旧/新病历密钥：`MEDITRUST_RECORD_KEY_OLD=<旧>`、`MEDITRUST_RECORD_KEY=<新>`。
4. 离线 Runner/脚本分批扫描 `medical_record` 与 `medical_record_version`：
   - 普通文本/快照列：仅处理 `ENC:v1:` 前缀值；旧密钥 `decrypt(value, oldKey)` → 新密钥 `encrypt(plain, newKey)` → 按主键 UPDATE。
   - `diagnoses` 列：trim 后若为 `"ENC:v1:..."` 标量，去引号取 token，旧密钥解密得 diagnoses JSON，新密钥重加密后重新包成 JSON 字符串标量再 UPDATE；裸 `ENC:v1:` token（容错形态）直接轮换；明文 JSON 数组跳过并计入“待 #86 迁移”。
   - 已能用新密钥解密的行视为已轮换，跳过（支持中断重跑）；旧密钥、新密钥都解不开的行**中止报错并回滚该批**，不返回明文、不覆盖原密文。
   - 记录 扫描/已轮换/已跳过(明文)/已跳过(已是新密钥)/失败 计数；分批事务，失败整体回滚。
5. **校验**：用新密钥启动后端；抽查病历读路径透明解密（三段文本、diagnoses、历史版本快照）、医生签署/验真、存证验真三条件通过；抽样比对解密后明文与备份一致；确认敏感列仍为 ENC:v1、无明文回退。
6. **回滚**：停应用，用第 1 步备份恢复密文列（或切回旧病历密钥环境变量 + 旧密文/旧镜像），用旧密钥启动确认；稳定一个回滚窗口后再归档旧密钥。**任何密钥丢失/错误都不降级为明文返回。**

## 8. 干跑与验证证据

配套纯逻辑干跑测试（真实服务 + 内存假密钥，不连 DB/链）：

```bash
cd HRIP_Backend_match
mvn -pl ruoyi-system -Dtest=KeyRotationDryRunTest test
```

`KeyRotationDryRunTest` 覆盖：

- **签名主密钥轮换**：旧主密钥生成/包裹 EC 私钥 → 旧密钥签署验真 → 旧密钥解包、新主密钥重包裹 → 新密钥签署且同一公钥验真通过、历史签名仍验通过；旧密文用新主密钥、新密文用旧主密钥、错主密钥签署均失败（fail-closed）。
- **病历主密钥轮换**：三段文本 + diagnoses JSON 标量 + 版本快照在旧密钥下加密 → 旧解新加 → 新密钥解密逐字段还原；轮换后重建病历 `MedicalRecordHasher.hash` 与轮换前相等（contentHash/签名/存证口径不变）；旧密文新密钥、新密文旧密钥均抛 `IllegalStateException`；ENC:v1 幂等不重复包裹。

**验证范围的诚实边界**：该测试是密码学/服务层离线干跑，证明轮换原语与不变量正确，使用的是一次性假密钥；它**不是**真实 MySQL + FISCO 演示环境的全栈轮换验收。本实现环境无可用 MySQL/Redis/FISCO 全栈，未执行 live 演示环境轮换；真实预发/生产轮换前，必须先在备份还原的临时库按第 6/7 步干跑与校验，全栈离线 E2E 与演示环境干跑统一在 #89（集成绿票）验收。文档与测试均不含真实密钥。

## 9. 与 #89 总 Runbook 的关系

本文件可作为 #89 一页运维总 runbook 的“密钥备份与轮换”章节并入；#89 负责启动/健康检查、断链与邮件不可用降级、三主链路回归、离线 E2E 与演示诚实口径的最终集成验收。若 #89 总 runbook 独立成稿，以其为准并回链本文件；密钥丢失/泄露的 fail-closed 与“不做自动在线轮换、不做用户自持密钥”口径在两份文档中保持一致。
