# ADR-0005 存证合约 V2 白名单治理与严格验真（不破坏 V1 历史锚定）

- 状态：已接受
- 日期：2026-12-24
- 相关：ADR-0001、ADR-0002、ADR-0003、ADR-0004、GLOSSARY.md

## 背景

阶段 0 源码审计发现，当前 `MedicalEvidence.sol` 的 `storeEvidence` 对任意调用者开放，且 `(recordId, versionNo, contentHash)` 一旦存在就直接幂等返回，不校验链上已存的 `doctorSignature`/`signerPubKey` 是否与本次提交一致。后端又存在三处叠加缺口：回执 `status == null` 被当成成功；上链后用本地传入参数冒充链上回读值；验真逻辑只在“链上签名非空且不同”时判失败，链上签名或公钥为空反而放行，且链上公钥从未与本地验签公钥强制比对。外部攻击者可用空签名抢占某三元组的 `evidenceKey`，使后续真实存证被静默忽略且系统误判 `trusted=true`。

此外，链账户统一使用后端单一 PEM 代发交易，医生签名采用 `secp256r1`（Solidity 无原生 ecrecover 支持），医生私钥由平台加密托管。换合约地址若只做全局配置替换，会导致锚定在旧地址的历史存证无法按新地址查到而断代。

## 决策

1. **严格验真规则不设兼容回退开关**。验真通过要求：哈希一致（复用签署时的规范化口径与签署版本固化公钥）、签名非空且数学验签通过（版本签名与证据表签名非空冲突判失败）、锚定合约上 `contentHash`/`doctorSignature`/`signerPubKey` 三者非空且与本地完全一致（`pubKeyChainMatch`）、本地交易哈希为合法 64 位 hex 且链上回执存在、`status` 为成功（非空、非 null、hex 解析为 0）、`to` 等于锚定合约地址且 `blockNumber` 一致（`txReceiptVerified`）。链不可达或回执缺失判未完成验证/不可信，返回结构化 `reasonCodes`，前端区分“数据不一致”“链暂不可达”“无权限”三种提示。
2. **先 1A 后 1B，两步上线**。1A 只改 Java 后端与幂等 SQL（继续写 V1）：上链前本地验签自检，上链后回读同一合约地址核对三项字段，删除“用链上值无条件覆盖本地签名/公钥”的恢复逻辑（仅当链上签名验签通过且公钥等于版本固化公钥时才允许补登回执）；修回执 `status` 判空与 `BcosSDK` 引用持有/`stop()` 清理；加 Redis 幂等锁、乐观锁、短事务拆分、`REQUIRES_NEW` 失败审计与后台对账任务（先查后有限退避重试，回执 revert 不自动重试）。1B 再部署 `MedicalEvidenceV2.sol` 并切换写入目标。
3. **V2 合约继承 V1 读取接口，新增准入与防分叉**。`pragma solidity ^0.4.25`，`getEvidence` 8 元组返回顺序、`EvidenceStored` 事件 topic 布局与 `evidenceKey` 算法保持与 V1 完全一致；`contentHash` 仍为 `string` 但强制 64 位 hex。新增：合约 `owner`（两步转移）与后端提交账户白名单 `submitters`（`onlySubmitter` 才能写 `storeEvidence`）；医生公钥链上登记与吊销（吊销只禁止新写入，不影响历史已上链记录查询与验真）；非空与长度格式校验；同一 `(recordId, versionNo)` 只允许一个 `contentHash`（`primaryKeyOf` 防分叉）；相同 key 已存在时签名与公钥必须与链上一致才幂等返回，否则 revert；`pause/unpause`；只读分页视图 `getRecordVersionCount`/`getRecordVersionAt`/`getVersionPrimaryHashKey`。不在链上做 secp256r1 签名验签，链下由后端严格验签配合。
4. **多合约共存，按存证自身锚定地址验真**。新增 `contract_registry` 台账（角色 `ACTIVE_WRITE` 全业务唯一、`READ_ONLY`、`PREPARING`）与锚定历史留痕。`storeEvidence` 只写当前 `ACTIVE_WRITE` 合约；`queryEvidence`/`verify` 按证据行自身锚定的 `contract_address`（及 `group_id`）查询，新增 `queryEvidenceAt(address, ...)` 能力。回滚只切回 `ACTIVE_WRITE` 指向 V1，**不回退验真严格性**。
5. **密钥与历史数据边界**。V2 `owner` 私钥离线保管，后端运行时不加载 owner 私钥；后端使用新生成的带密码干活账户 PEM（绝不把旧泄露地址加入 V2 白名单）；`conf/`、`account/*.pem` 移出 `src/main/resources` 不进 jar。历史 `EVIDENCED` 先只读分三摞：健康的不动；仅缺本地交易哈希的从链上找回原交易补登（不发新交易）；链上锚定无效（如被空签名抢占）的如实判不可信，经管理员逐条确认后将原始有效签名重锚定到 V2 并记录历史锚定凭据（本地签名已污染的须责任医生重签，不硬搬）。签名托管模式（代签）本阶段保留并在验收文档显式披露其信任边界。
6. **遵守既有 ADR 的演进边界**：
   - 对 **ADR-0001**：继续不整体重构 `BlockServiceImpl`；本阶段新增的严格验真判定、合约登记表路由、超时对账与重锚定逻辑放入独立的深模块（`service/blockchain/` 下的专职组件），`BlockServiceImpl` 与 `MedicalRecordEvidenceService` 仅保留业务编排与薄调用点，避免向巨型类继续堆叠新规则。
   - 对 **ADR-0002**：不扩展已部署的 `MedicalEvidence`（V1 合约代码零改动，链上数据零修改）；新合约 `MedicalEvidenceV2.sol` 作为独立新合约另行部署，延续“旧合约只读、独立合约存证”的思路，仅将寻址方式从单一配置地址演进为“按存证自身锚定地址寻址”。
   - 对 **ADR-0003**：V2 上链业务字段仍限于 `recordId`、`versionNo`、`contentHash`、`doctorSignature`、`signerPubKey`（加链上元数据与公钥白名单状态，公钥本就随证据上链），病历正文、诊断、授权关系继续不上链。

## 理由

- **先堵验真后门再换合约**：空签名误判、`status=null` 判成功与入参冒充链上值都能在 Java 侧修复，1A 不依赖新合约部署即可先消除“不可信判可信”的主路径。
- **为什么 V2 不直接链上验签**：FISCO BCOS 2.x 的 Solidity 0.4.25 内置 ecrecover 面向 secp256k1，而现有医生签名体系是 secp256r1，强改签名曲线会使历史签名无法复用。用 `onlySubmitter` + 医生公钥链上登记/吊销把“谁能写入、允许哪些医生公钥”锁在链上，用后端链下验签保证签名数学有效性，是保留历史数据前提下最务实的组合。
- **为什么公钥白名单吊销不影响历史验真**：医生换钥或离职不应让既往病历失去可验证性；吊销的语义是“不再允许用此公钥产生新锚定”。
- **为什么不缓存“链上未找到”结果**：未命中缓存会把“刚上链但事件回扫窗口暂未覆盖/暂时未查到”放大成持续假阴性；只缓存正向命中结果更安全。

## 后果

- 数据库需新增 `contract_registry` 与锚定历史表，并为 `medical_record_evidence` 增量增加合约外键/群组、交易状态、`pending_tx_hash`、重试与失败码列（遵循幂等升级链规范，只加可空列/带默认值列；`UNIQUE(record_id, version_no)` 待存量重复数据预检报告确认后再决定是否补加）。需将公钥快照固化到病历版本，保证换钥后历史版本仍能独立验真。
- 历史被污染锚定的记录在严格验真上线后会如实显示为“不可信/不一致”，这是预期纠正而非误伤，需配套重锚定工具与管理员确认界面收敛。
- 采用医生公钥链上白名单意味着新医生首次存证前需由合约 owner 将公钥登记上链（人工/半自动脚本步骤），引入了公钥登记运营流程。
- 超时对账任务引入后台调度，需用 Redis 锁保证多实例部署时只有单实例执行同一批次，并限制最大自动重试次数防刷链。
- 代签信任边界、链账户统一代发交易的 `submitter` 语义限制仍需在面向评委/用户的说明中如实披露。
