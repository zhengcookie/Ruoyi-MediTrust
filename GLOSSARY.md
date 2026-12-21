# GLOSSARY.md

本文件定义本项目中的领域术语。术语一旦在此确定，代码、文档与答辩口径必须一致；出现新术语先加到这里再使用。

## 链与存证

**联盟链（consortium chain）** — 由多个已知机构共同维护、准入受控的区块链。本项目以 FISCO-BCOS 搭建，参与方为医院与平台方，不对外公开记账权。

**存证（evidence）** — 把某份数据的哈希与签署信息写入链上，使该数据的存在与内容此后可被第三方独立验证。本项目的存证对象是**病历的某一个版本**。

**验真（verify）** — 判定"这份病历是否与链上记录一致"的动作。本项目要求三个条件同时成立：重算哈希与链上一致、签名可用链上公钥验通、链上确有该证据。**只查本地数据库不算验真。**

**contentHash** — 病历内容按固定字段顺序规范化后求得的 SHA-256 十六进制串。规范化规则见 `MedicalRecordCanonicalizer`，哈希实现见 `MedicalRecordHasher.java:26-48`。

**evidenceKey** — 链上证据的复合主键：`keccak256(recordId, versionNo, contentHash)`。同一份内容重复提交得到同一 key，合约直接返回旧 key（`MedicalEvidence.sol:39-42`），这是链上幂等。

**存证状态** — `PENDING`（已落库待上链）→ `EVIDENCED`（交易成功且回执有效）或 `FAILED`（失败，附 `fail_reason`）。失败不自动重试，当前需人工重投。

**真实链上回执（real on-chain receipt）** — 满足 `MedicalRecordEvidence.isRealChainReceipt()` 的回执：状态为 `EVIDENCED`、交易哈希为 `0x` 开头的非占位值，且存证合约非 seed 占位值。seed 行的本地占位 marker 不是真实回执；列表、管理员元数据与验真响应都只能把它投影为 `PENDING`，不得带出 txHash / blockNumber / contractAddress / evidenceTime 或 `EVIDENCED`。

**代签（custodial signing）** — 医生私钥由平台加密保管、由平台代为签名。与"用户自持私钥"相对，法律意义上不等同于本人签署。本项目当前采用代签，见第 7.2 节。

## 业务与治理

**病历版本（record version）** — 一份病历的一次内容快照，`version_no` 递增。一版本一存证；历史版本快照存 `medical_record_version`，用于验真时重算当时内容。

**主治关系** — 医生与患者之间存在诊疗关系，是读取病历的默认依据之一（另一依据是显式授权）。

**授权（authorization）** — 患者把某份病历在指定时间段内授权给某位医生，存 `medical_record_authorization`，带 `expires_at` 与 `revoked_at`。授权关系**未上链**。

**访问策略（access policy）** — 集中判定"谁能读哪份病历"的逻辑，实现在 `MedicalAccessPolicy.java:57-91`。判定顺序：主治 → 有效授权 → 拒绝（默认拒绝）。管理员默认不可读正文。

**审计（audit log）** — 业务动作的留痕，存 `medical_audit_log`，actor 脱敏。16 处业务调用点双写。

**幂等升级链（idempotent migration chain）** — `sql/upgrade_t*.sql` 系列脚本，按序号执行、可重复执行、每步配回滚。用于在既有库上增量演进而不重建。

## 身份与访问

**认证主体（principal）** — 系统内唯一可认证、可授权的身份锚点。本项目以 RuoYi `sys_user` 为认证主体；医疗业务身份必须挂接到认证主体，不单独作为授权真值。_避免_：以前端传入的用户 ID 作为授权主体。

**医疗身份档案（medical user profile）** — 认证主体在医疗域的一对一扩展档案，记录医疗角色类型、链上身份绑定及必要业务画像；缺失或不完整时医疗敏感操作按失败关闭处理。_避免_：把 legacy `info/users` 行当作运行时真值。

**医疗行为主体（medical actor）** — 已认证主体经身份解析后形成的当前访问主体，携带角色与医疗身份档案信息，供授权判定与业务流程使用。_避免_：Controller/Service 直接信任请求参数中的用户身份。

**链上身份绑定（chain identity binding）** — 医疗身份档案与联盟链上用户身份的对应关系（至少包含链上用户 ID 与链上身份名）。用于链相关业务流程，不作为登录授权真值。

**资源归属（resource ownership）** — 预约、病历等业务资源与认证主体之间的责任关系（如患者本人、责任医生）。归属判定依据资源归属字段与当前医疗行为主体；姓名字符串仅可作展示快照或迁移兼容，不作授权依据。_避免_：按姓名匹配做运行时授权。

## 项目与赛项

**训练基线系统** — 本项目现在的定位：一套能真实跑通存证闭环的既有系统，用来训练与演示能力，**不是参赛作品本体**（见假设 A6）。

**在线演示（online demo）** — 面向评委的公网试用部署：只开放 `demo_patient` / `demo_doctor` / `demo_admin` 三个虚构演示账号，关闭自助注册、验证码发送与找回密码，数据可由 seed 重置。公网入口只允许 HTTPS；natapp Free 的 HTTP-only 隧道只能作为显式启用的实验诊断，不得用于演示账号登录或发送凭证。起停见 `deploy/online-demo/RUNBOOK.md`。

**GZ036** — 全国职业院校技能大赛高职组「区块链技术应用」赛项代码。本次参赛为 2027 年 1 月省赛。

**职业素养（5 分）** — 赛项评分项之一，考现场规范、提交纪律、工位标识。

**群组（group）** — FISCO-BCOS 中相互隔离的一组节点与账本。赛项要求多群组组网，本项目目前为单群组。

**观察节点（observer）** — 只同步、不出块的节点。赛项模块一考核项，本项目未练过。

**WeBASE** — 赛项指定的链管理平台（1.5.5+），提供节点管理、合约 IDE、交易查询。本项目用 Java SDK 直连，**未使用 WeBASE**。

**Caliper** — 赛项指定的压测工具（0.2.0+）。本项目未接入。
