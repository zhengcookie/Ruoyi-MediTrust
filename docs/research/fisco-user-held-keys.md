# FISCO-BCOS 2.9 用户持钥与交易签名可行性（研究笔记）

> 对应地图 #2 票 #6「研究 FISCO-BCOS 2.9 用户持钥与交易签名可行性」。
> 版本基线：**java-sdk 2.9.1**（本仓库实际依赖，`ruoyi-common/pom.xml` 声明；结论另用仓库内实测 jar `fisco-bcos-java-sdk-2.9.1.jar` 的 `javap` 签名交叉核对）＋ **FISCO-BCOS 2.9.0 官方文档**（`release-2.9.0` 文档站）。
> 调研日期：2026-12-09。本机链节点未启动（127.0.0.1:20200 不通），**未做端到端上链验证**，全部结论来自源码/官方文档/jar 签名。
> 标注体系：**[官方支持]** 有官方文档或 SDK 源码直接支撑；**[可行·需自研]** 官方能力可组合但仓库/应用层要自己写；**[不可行/未验证]** 链或 SDK 层面没有该能力，或本次未能验证；**[代码事实]** 直接读本仓库代码得出。

---

## 0. 结论速览

| # | 问题 | 结论 | 性质 |
|---|---|---|---|
| 1 | SDK 如何创建/导入/托管用户密钥 | 创建 `cryptoSuite.createKeyPair()`；导入支持十六进制私钥、PEM、PKCS12；保存支持 PEM/P12。SDK **不托管**密钥——它只要求把私钥交给它签名（HSM 除外），"托管"必须由应用自己搭 | [官方支持]（创建/导入/保存）；[可行·需自研]（托管） |
| 2 | `sdk.crt`/`sdk.key` 与账户私钥的区别；换密钥要不要换证书 | **完全两回事**。证书是 SDK 与节点之间 SSL **双向认证**的传输层凭证；账户私钥是业务身份（地址由私钥公钥算出）。**换用户私钥不需要换证书**；反过来证书只代表"这台后端"，与"哪位用户"无关 | [官方支持] |
| 3 | 用用户密钥签名发交易；后端如何验证"是这位医生签的" | SDK 支持三种方式：进程内用用户 keypair 签、客户端签好后端转发 `sendRawTransactionAndGetReceipt`、外部签名服务（`RemoteSignProviderInterface`）。**验证**：节点用签名 v,r,s 校验交易合法性并**由 vrs 恢复出 sender**，所以 `receipt.from`/`tx.from` 是密码学结论而非客户端自述 | 签名/发送/取 from：[官方支持]；不信任节点自己 ecrecover：[可行·需自研] |
| 4 | 丢钥/换设备恢复；托管与社交恢复 | 链上**没有**密钥恢复、也没有地址轮换：账户地址即身份，本仓库合约 `users[].account` 只在 `register` 写一次。可用的托管是 HSM（官方支持）与 WeBASE-Sign（官方生态的托管签名服务）；**社交恢复没有官方支持**，要做只能新地址＋合约多签/守卫者投票换绑，必须改合约 | HSM/托管签名：[官方支持]；社交恢复：[可行·需自研]；链上原生恢复：[不可行] |
| 5 | 与"单密钥代签"的兼容路径 | 可渐进，三层：**A** 后端按用户加载 keypair（不改合约，改动最小）→ **B** 签名搬到客户端/托管服务、后端只转发已签名交易（不改合约）→ **C** 合约加 `msg.sender` 校验＋账户换绑（须重部署＋数据迁移） | A/B：[官方支持]；C：[可行·需自研] |
| 6 | 最关键的反直觉点 | 现在**即使让用户持钥，链上也管不住"谁能改谁"**：合约全篇 `msg.sender` 只出现在 `register` 的两处（写入 + 事件），`updateUser`/`createMedicalRecord`/`updateMedicalRecord`/`complete*`/`delete*` 都没有身份校验。用户持钥带来的只是"交易可追溯、可验证签名者"，不是"越权被拒绝" | [代码事实] |

**给决策的一句话**：如果目标只是"链上能证明这条记录是某位医生写的"，A 步就能做到（收 `receipt.from` 做断言），成本最低；如果目标是"别人冒充不了"，必须先改合约（C 步），而 C 步要重部署并迁移合约里已有的用户/预约/病历数据，风险远大于 A/B。

---

## 1. 现状（代码事实）

| 位置 | 现状 |
|---|---|
| [ApplicationContext.java:87-93](../../HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/ApplicationContext.java) | 只有一个 `CryptoKeyPair` bean，取自 `client.getCryptoSuite().getCryptoKeyPair()`，即 `[account]` 配置加载的那把 pem 私钥 |
| `application.yml` `fisco.account.accountFilePath` | 指向 `0Admin_key_0xb4f9....pem`（**PEM 明文私钥**），无口令 |
| [BlockServiceImpl.java:44,51](../../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/service/impl/BlockServiceImpl.java) | 每个方法 `MedicalPlatform.load(contractAddress, client, cryptoKeyPair)`——**每次调用都新建合约包装对象**，但 signer 永远是同一把后端私钥 |
| [MedicalPlatform.java:119,911](../../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalPlatform.java) | 包装类构造器只接受 `CryptoKeyPair`，没有接受 `TransactionProcessor` 的重载（无法直接接远程签名） |
| [MedicalPlatform.sol:81](../../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalPlatform.sol) | `register` 把 `msg.sender` 写进 `users[].account`，并发 `UserRegistered(userId, msg.sender, ...)` 事件 |
| [MedicalPlatform.sol:199-206](../../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalPlatform.sol) | `updateUser(uint userId, ...)` **无任何身份校验**：谁发交易都能改任意 userId 的姓名/性别/年龄/邮箱 |
| `MedicalPlatform.sol` 全文 | `msg.sender` 只出现 2 次（81、92 行），即"写入 + 事件"；`createAppointment`/`createMedicalRecord`/`updateMedicalRecord`/`complete*`/`delete*` 全靠调用方传入的 userId 与姓名，**没有**"必须是本人/本人医生"的校验 |

推论：当前架构下，"谁写的"在链上唯一的痕迹是**交易的发送方地址**，而这个地址现在恒等于后端地址——所有用户共用一个 `from`，所以链上完全无法区分操作人。这是"用户持钥"真正要解决的问题。

---

## 2. Q1：`CryptoKeyPair` 的创建 / 导入 / 托管

### 2.1 官方支持的四种用法 [官方支持]

| 用途 | 做法 | 出处 |
|---|---|---|
| 随机生成 | `new CryptoSuite(CryptoType.ECDSA_TYPE).createKeyPair()` → `getAddress()` | [账户管理](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/key_tool.html) §2；[CryptoSuite.java:339](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-crypto/src/main/java/org/fisco/bcos/sdk/crypto/CryptoSuite.java) |
| 从十六进制私钥导入 | `createKeyPair(String hexPrivateKey)` 或 `CryptoSuite(int cryptoType, String hexedPrivateKey)` | key_tool §1.1；[CryptoKeyPair.java:162](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-crypto/src/main/java/org/fisco/bcos/sdk/crypto/keypair/CryptoKeyPair.java) |
| 从 PEM / P12 文件导入 | `cryptoSuite.loadAccount("pem"\|"p12", path, password)` | key_tool §1.3/§1.4；CryptoSuite.java:152-166 |
| 保存 | `storeKeyPairWithPem(path)` / `storeKeyPairWithP12(path, password)`；`keyStoreDir` 下按地址命名 | key_tool §3；CryptoKeyPair.java:234-267 |

地址算法（ECDSA 链）：对公钥做 keccak256，取后 20 字节，与以太坊兼容 — [创建和使用账户](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/account.html)。

### 2.2 SDK 不托管密钥 [代码事实]

`loadAccount` 的终点是 `createKeyPair(keyTool.getKeyPair())`：私钥被装进一个 `java.security.KeyPair` 放进内存对象。也就是说 **SDK 只是"要一把能签名的私钥"**，它在进程内使用明文私钥；唯一的例外是国密 HSM 分支（`cryptoProvider=HSM` → `loadSDFInternalAccount(keyIndex, password)`，私钥不出硬件）——见 CryptoSuite.java:76-92、137-144。所以"用户持钥"在本项目里必然要回答一个前置问题：**这把私钥最终落在谁的内存/磁盘上**。SDK 不提供任何密钥托管、加密落库、口令派生、备份能力。

### 2.3 最小改造（针对本仓库）[代码事实]

因为 `MedicalPlatform.load(address, client, credential)` 每次调用都新建包装对象，而包装对象的 `TransactionProcessor` 就是用传入的 `credential` 构造的（[Contract.java:121-122](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/contract/Contract.java)），**把 signer 换成用户密钥只需要改传参**：

```java
// 现在（所有用户共用一把后端私钥）
MedicalPlatform platform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
// 改造后（每位用户一把）
MedicalPlatform platform = MedicalPlatform.load(contractAddress, client, userKeyPairOf(userId));
```

配套三点：

1. `userKeyPairOf(userId)` 用 `cryptoSuite.createKeyPair(hexPrivateKey)` 或 `loadAccount("p12", ...)` 生成/加载用户密钥；密钥建议 **P12（口令加密）** 而不是 PEM（明文）——[创建和使用账户](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/account.html) 明确"PEM 格式使用明文存储私钥，而 PKCS12 使用用户提供的口令加密存储"。
2. **不要**用 `client.getCryptoSuite().setCryptoKeyPair(...)` 切用户：`ClientImpl` 只有一份 `final CryptoSuite`（[源码](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-service/src/main/java/org/fisco/bcos/sdk/client/ClientImpl.java)；实测 jar：`private final CryptoSuite cryptoSuite; public CryptoSuite getCryptoSuite()`），而 `CryptoSuite` 里只有**一个** `cryptoKeyPair` 字段（CryptoSuite.java:374-377）。共享单例上改它，并发请求会互相串签名者。必须走参数传递。
3. 需要断言发送方时用 `contract.getCurrentExternalAccountAddress()`（Contract.java:440-441，返回 `credential.getAddress()`）。

---

## 3. Q2：证书（`sdk.crt`/`sdk.key`）与账户私钥

### 3.1 两个身份，两条链路 [官方支持]

| | 证书 `ca.crt` / `sdk.crt` / `sdk.key` | 账户私钥 `.pem` / `.p12` |
|---|---|---|
| 作用 | SDK 与节点建 SSL **双向认证**连接，证明"这个 SDK 是链认可的客户端" | 对交易签名，决定交易的 `from` 与合约里的身份 |
| 配置项 | `[cryptoMaterial]` 的 `certPath`（其下 `ca.crt`/`sdk.crt`/`sdk.key`，可另配 `caCertPath`/`sslCertPath`/`sslKeyPath`/`cryptoProvider`）— [CryptoMaterialConfig.java:57-130](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-core/src/main/java/org/fisco/bcos/sdk/config/model/CryptoMaterialConfig.java) | `[account]` 的 `accountFilePath`/`accountFileFormat`/`accountAddress`/`accountPassword` — [AccountConfig](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-core/src/main/java/org/fisco/bcos/sdk/config/model/AccountConfig.java) |
| 换掉的影响 | 断开/无法连节点 | 交易签名者变化，链上身份变化 |
| 官方原文 | "FISCO BCOS作为联盟链，SDK连接区块链节点时通过SSL进行双向认证" — [Java SDK 配置说明](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk.html) §证书配置 | "账户的私钥可以存储在数据库中或者本地文件" — account.html |

### 3.2 结论

- **换用户私钥不需要换证书**，也不需要为每个用户发一套证书。证书是部署单元（后端/网关）的身份，不是用户身份。
- 反过来要小心：2.5 版起"**SDK 只能连本机构节点**"（证书与节点目录绑定，见配置说明 §证书配置），所以"用户自己的手机直接连节点"当前不可行——必须给每台设备单独下发该节点目录下的 `sdk.crt/sdk.key`，这既不安全也不可运维。
- 因此正确的分层是：**用户密钥只在用户端/签名服务里用；`sdk.crt`/`sdk.key` 永远只放在你控制的后端，后端负责把已签名交易转发上链**。这也顺带解决了"证书泄露＝整个后端可被冒用"的暴露面问题。

---

## 4. Q3：用用户密钥签名发送，以及"怎么验证是这位医生签的"

### 4.1 三种签名位置 [官方支持]

| 方式 | 机制 | 适用 |
|---|---|---|
| **进程内直签** | `Contract` 用传入 `credential` 构造 `TransactionProcessor`，逐笔 `sendTransactionAndGetReceipt(to, data, credential)` → `client.sendRawTransactionAndGetReceipt(signedTx)`（[TransactionProcessor.java:59-62](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/manager/TransactionProcessor.java)） | 后端托管用户密钥（A 步） |
| **客户端签好，后端转发** | 客户端产出已签名交易字符串，后端调 `client.sendRawTransactionAndGetReceipt(signedData)`（`Client` 接口实测存在该方法） | 用户自持密钥（B 步），后端只做 relay |
| **外部签名服务** | `AssembleTransactionWithRemoteSignProcessor` ＋ 实现 [`RemoteSignProviderInterface`](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/signer/RemoteSignProviderInterface.java)（`requestForSign(byte[] dataToSign, int cryptoType)` / 异步版本），官方说明"可以是调用硬件加签机服务，也可以是调用外部托管的签名服务" — [集成外部签名服务调用合约](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/remote_sign_assemble_transaction.html) | 密钥在 HSM / 独立签名服务 / 第三方托管 |

关键细节：外部签名服务拿到的 `dataToSign` 是**未签名交易的 RLP 哈希**，而该哈希只由 `RawTransaction` 算出、与 `cryptoKeyPair` 无关（[TransactionEncoderService.java:64-66](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/codec/encode/TransactionEncoderService.java) 里 `encodeAndHashBytes` 只用了 `rawTransaction`）。**即：组装方完全不需要私钥，私钥只在签名侧**——这正是"用户持钥、平台组装"能成立的原因。

### 4.2 后端如何验证"这笔交易是这位医生签的"

**协议层是密码学保证，不是自述**：

- 交易结构里 `vrs` 的定义是"交易发送方对交易 7 字段 RLP 编码后的哈希值签名生成的数据"，`sender` 字段的定义是"**交易发送方地址，基于 vrs 生成**" — [数据结构与编码协议](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/design/protocol_description.html)。
- 节点收到交易先"通过验证交易签名的方式验证一笔交易是否合法" — [区块链交易流程](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/design/tx_procedure.html)。

所以后端只要：

1. 拿到交易回执 `receipt.getFrom()`（或事后 `client.getTransactionByHash(hash).getTransaction().getFrom()`），把它与"该用户注册时链上记录的 `users[].account`"比对；
2. 不一致就拒绝落库/拒绝返回成功。

这两步只用 SDK 现有的 [`TransactionReceipt.getFrom()`](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-core/src/main/java/org/fisco/bcos/sdk/model/TransactionReceipt.java)（jar 实测 `getFrom()`/`getTo()`/`getInput()`）与 [`JsonTransactionResponse`](https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-service/src/main/java/org/fisco/bcos/sdk/client/protocol/model/JsonTransactionResponse.java)（另带 `getSignature()` → `{r,s,v}` 与 `calculateHash(CryptoSuite)`），**属于 [官方支持]**。

**但要独立复算"地址是不是从签名恢复出来的"就不行**：2.9.1 jar 里没有任何 ecrecover / 地址恢复工具（全量类名扫描只命中 `RecoverGroup`，与签名无关）。若坚持"不信任节点返回的 from"，需要用 BouncyCastle 按 secp256k1 自己做 public key recovery → **[可行·需自研]**，且不属于本期必要项（信任边界上节点本来就是共识方）。

### 4.3 关键限制：签名能"证明"，不能"拦住"

即使改造完成，**合约本身仍不校验 `msg.sender`**（见 §1）。后果：

- 一个持钥用户 A 依然可以对任意 `userId` 调 `updateUser`，链上会留下"A 的地址改了 B 的资料"的痕迹，交易**不会失败**；
- 后端即便校验"发送者是否等于操作人"，也只是后端自律，不是链上约束；绕过后端直连节点的参与者不受约束。

要"链上也拒绝越权"，必须改合约（`require(msg.sender == users[userId].account)`）并**重新部署**：合约地址写在 `application.yml` 的 `fisco.contractAddress.asset`，且用户/预约/病历全在合约 storage 里（`userIdCounter`/`appointmentCounter`/`recordCounter`），**重部署＝整段数据迁移**。这是本票最重要的风险结论。

---

## 5. Q4：丢钥、换设备、托管与"社交恢复"

### 5.1 链上没有恢复机制 [不可行]

- 地址由公钥单向算出（keccak256 后 20 字节），私钥丢失无法从地址反推 — account.html。
- 本仓库合约 `users[].account` 只有 `register` 一处赋值，**没有 updateAccount**（sol 全文 `account` 只出现在 15/66/81/154/163 行）。
- 链级权限（委员/运维/用户表写权限）也是按**账户地址**授予的白名单（`grantCommitteeMember`/`grantOperator`/`grantUserTableManager`，默认不检查、一旦配置就生效）— [账户权限控制](https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/permission_control.html)。地址换了，历史权限不会自动跟过去，需要重新授权。
- 结论：**在 FISCO-BCOS 2.x 上"丢钥即丢身份"**，这是链的语义，不是配置问题。医疗场景里如果"患者丢手机＝病历永久不可访问"，产品上是不可接受的，所以不能只做"用户自持密钥"。

### 5.2 现成的托管/增强做法 [官方支持]

| 方案 | 官方依据 | 说明 |
|---|---|---|
| **HSM 硬件加密机** | SDK `cryptoProvider=HSM` + `loadSDFInternalAccount(keyIndex, password)`（CryptoSuite.java:76-92/137-144）；文档把"调用硬件加签机"列为合法用法 | 私钥不出硬件，最适合"平台托管但不裸奔"；国密链 |
| **WeBASE-Sign 托管签名服务** | [概要介绍](https://webasedoc.readthedocs.io/zh-cn/latest/docs/WeBASE-Sign/README.html)："本系统为签名服务子系统。功能：管理公私钥、对数据进行签名"；[接口说明](https://webasedoc.readthedocs.io/zh-cn/latest/docs/WeBASE-Sign/interfaces.html) 提供 `newUser`/`importPrivateKey`/停用用户/用户列表/数据签名 | 官方生态里"平台托管用户密钥 + 提供签名 API"的成熟形态，按 `appId + signUserId` 隔离 |
| **本地加密文件备份** | P12 口令加密 vs PEM 明文（account.html） | 兜底手段，必须解决口令保管，否则等于没加密 |

### 5.3 社交恢复：没有官方支持，只能自研 [可行·需自研]

FISCO 2.x 没有账户抽象、没有门限签名、没有"用另一把钥匙换绑身份"的链上原语。要在本项目实现恢复，最小可行设计是改合约：

- `users[].account` 之外增加 `guardians[]`（如 2 位患者亲属 + 1 位平台）与 `updateAccount(newAddr, approvals[])`，达到阈值才允许换绑；
- 换绑本身也要发交易，**交易由谁签**需要事先约定（守门人各自的钥匙，或平台托管钥匙）；
- 换绑事件必须上链留痕（`AccountRebound(userId, oldAddr, newAddr)`），否则恢复本身成为新的越权入口。

这一整套是"应用层/合约层产品能力"，不是 SDK 能力，工作量与风险都应当单独立票。

---

## 6. Q5：与"单密钥代签"的渐进式兼容路径

### 6.1 三段式路线

| 阶段 | 改什么 | 不改什么 | 代价/风险 |
|---|---|---|---|
| **A. 后端按用户持钥**（1–2 天，推荐先做） | 用户注册时生成 keypair（P12 加密存库或 KMS），`BlockServiceImpl` 每次调用传该用户的 keypair；写 DB 前断言 `receipt.getFrom()` 等于该用户地址 | 合约、证书、前端都不动 | 密钥仍在服务端（"代持"）；需并发安全（每请求独立 keypair，见 §2.3）；老用户 `account` 已是后端地址 → 回填只能标记 `legacy`，不能伪造 |
| **B. 签名搬到客户端/托管服务** | 前端/移动端或独立签名服务持钥并签交易；后端只 `sendRawTransactionAndGetReceipt`（同时要接受 nonce/blockLimit 由谁填、重试要重签） | 合约不动 | 前端要引入钱包概念；远程签名路径需重构调用层（现有包装类只吃 `CryptoKeyPair`，要么换新版 sol2java 生成、要么用 `ContractLoader` + abi 直接调） |
| **C. 合约加身份校验 + 账户换绑** | 合约加 `msg.sender` 校验、`updateAccount`、恢复事件；重部署 → 改 `fisco.contractAddress.asset` → 迁移合约 storage 里的用户/预约/病历 | SDK 调用方式不变 | **风险最高**：地址变更、数据迁移、老数据 `account` 全是后端地址需要治理；现状测试（`LoginIdContractTest`）依赖链 |
| **D. 社交恢复/多签** | 见 §5.3 | — | 独立立项 |

### 6.2 兼容性要点（避免改造卡住）

1. **老数据不可伪造**：存量用户 `users[].account` = 后端地址。只能按"legacy 用户"处理：新流程不假设其地址可用；老用户首次"领钥"应走一次显式的绑定操作（A 步可在后端代签一笔 `bindAccount`，前提是合约里有这个函数——**当前没有，需 C 步**）。
2. **调用读路径不受影响**：查询类走 `executeCall`，`from` 只是调用参数、不签名（Contract.java:213-214），改造不必动读路径。
3. **并发与重放**：交易含 `chainId`/`groupId`/`blockLimit`/`nonce` 字段（见编码协议），跨链/跨群组重放有防护；但**同一用户密钥被并发使用时 nonce 会冲突**，需要串行化或按用户排队。
4. **可观测**：改造后应把 `receipt.getFrom()` 落审计表，与业务操作人一并记录——这是"用户持钥"唯一立刻可用的收益。

---

## 7. 未知与未验证

| 项 | 状态 |
|---|---|
| 端到端上链验证 | **未做**：本机节点未启动（127.0.0.1:20200 不通），无链可测 |
| 线上部署的合约字节码是否等于仓库 `MedicalPlatform.sol` | **未验证**：需节点/浏览器核对，影响"改合约需不需要迁移"的判断 |
| 仓库包装类能否直接接远程签名 | **未验证**：`MedicalPlatform.java` 仅有 `CryptoKeyPair` 构造器（119 行），推测需重生成或用 `ContractLoader`，未跑通 |
| 前端/移动端是否具备官方签名能力 | **未验证**：2.9.1 官方 SDK 以 Java/其他语言为主，浏览器端持钥方案需另行调研（Node.js/Android SDK 存在，能力边界未查） |
| P12 口令托管方案（KMS/Kek 轮换） | **未调研**：属密钥托管工程问题，不是 FISCO 特性 |

---

## 8. 来源清单（一手）

**官方文档（release-2.9.0 文档站，与 SDK 2.9.1 同代）**
- Java SDK · 配置说明（证书配置/SSL 双向认证/2.5+ 限本机节点）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk.html
- Java SDK · 账户管理（创建/导入 PEM·P12/保存）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/key_tool.html
- Java SDK · 密码学模块（签名/验签接口）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/crypto.html
- Java SDK · 集成外部签名服务调用合约（`RemoteSignProviderInterface`）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/remote_sign_assemble_transaction.html
- Java SDK · 交易的组装与发送详解（RawTransaction→哈希→外部签名→拼接→发送）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/sdk/java_sdk/make_transaction.html
- 创建和使用账户（地址算法、PEM 明文/P12 加密、私钥可存数据库或本地）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/account.html
- 账户权限控制（按地址授予委员/运维/用户表权限）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/permission_control.html
- 区块链交易流程（节点验证交易签名）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/design/tx_procedure.html
- 数据结构与编码协议（`vrs` 定义、`sender` 基于 vrs 生成）：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/design/protocol_description.html

**Java SDK 源码（GitHub tag v2.9.1，与 pom 版本一致）**
- `CryptoSuite.java`（loadAccount / createKeyPair / setCryptoKeyPair / HSM 分支）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-crypto/src/main/java/org/fisco/bcos/sdk/crypto/CryptoSuite.java
- `CryptoKeyPair.java`（createKeyPair(hex) / storeKeyPairWithPem / getAddress）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-crypto/src/main/java/org/fisco/bcos/sdk/crypto/keypair/CryptoKeyPair.java
- `Contract.java`（credential → TransactionProcessor，getCurrentExternalAccountAddress）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/contract/Contract.java
- `TransactionProcessor.java`（sendTransactionAndGetReceipt / createSignedTransaction）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/manager/TransactionProcessor.java
- `TransactionProcessorFactory.java`（createAssembleTransactionProcessor / createAssembleTransactionWithRemoteSignProcessor）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/manager/TransactionProcessorFactory.java
- `RemoteSignProviderInterface.java`：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/signer/RemoteSignProviderInterface.java
- `TransactionEncoderService.java`（encodeAndHashBytes 只用 rawTransaction 算哈希）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-transaction/src/main/java/org/fisco/bcos/sdk/transaction/codec/encode/TransactionEncoderService.java
- `CryptoMaterialConfig.java` / `AccountConfig.java`（证书配置项与账户配置项是两套，互不影响）：https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-core/src/main/java/org/fisco/bcos/sdk/config/model/CryptoMaterialConfig.java 、 https://github.com/FISCO-BCOS/java-sdk/blob/v2.9.1/sdk-core/src/main/java/org/fisco/bcos/sdk/config/model/AccountConfig.java

**官方生态（托管签名）**
- WeBASE-Sign 概要介绍：https://webasedoc.readthedocs.io/zh-cn/latest/docs/WeBASE-Sign/README.html
- WeBASE-Sign 接口说明（newUser / importPrivateKey / 签名）：https://webasedoc.readthedocs.io/zh-cn/latest/docs/WeBASE-Sign/interfaces.html

**仓库内实测**
- `fisco-bcos-java-sdk-2.9.1.jar`（`build/loop/ex/BOOT-INF/lib/`，与本仓库 pom 声明版本一致）经 `javap` 核对：`CryptoKeyPair.createKeyPair(String)`、`CryptoSuite.loadAccount(String,String,String)`、`Client.sendRawTransactionAndGetReceipt(String)`、`Client.getTransactionByHash`、`TransactionReceipt.getFrom()`、`JsonTransactionResponse.getSignature()`→`{r,s,v}`、`ClientImpl` 持有单一 `private final CryptoSuite`；全量类名无 ecrecover 工具。
