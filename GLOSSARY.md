# GLOSSARY.md

本文件定义本项目中的领域术语。术语一旦在此确定，代码、文档与答辩口径必须一致；出现新术语先加到这里再使用。

## 链与存证

**联盟链（consortium chain）** — 由多个已知机构共同维护、准入受控的区块链。本项目以 FISCO-BCOS 搭建，参与方为医院与平台方，不对外公开记账权。

**存证（evidence）** — 把某份数据的哈希与签署信息写入链上，使该数据的存在与内容此后可被第三方独立验证。本项目的存证对象是**病历的某一个版本**。

**验真（verify）** — 判定"这份病历的某个历史版本是否与链上存证一致"的动作。要求同时满足：按当时规范化规则重算的哈希与签署哈希及链上哈希一致；非空签名能由签署时固化的医生公钥数学验通，且链上公钥与之一致；锚定合约上确有该证据且链上哈希、签名、公钥均非空并逐项一致；对应交易回执真实存在、执行成功且目标合约地址与区块高度吻合。**只查本地数据库不算验真，链上签名为空一律不算验通，不为兼容历史记录放宽规则。** 验真结论区分"一致（可信）""不一致（确定不可信）"与"链不可达等暂时无法完成验证（不作可信承诺）"三种，互不混淆。

**contentHash** — 病历内容按固定字段顺序规范化后求得的 SHA-256 十六进制串。规范化规则见 `MedicalRecordCanonicalizer`，哈希实现见 `MedicalRecordHasher.java:26-48`。

**evidenceKey** — 链上证据的复合主键：`keccak256(recordId, versionNo, contentHash)`。V2 合约对同一 `(recordId, versionNo)` 只接受一个 `contentHash`（禁止同版本分叉出不同哈希）；相同 `evidenceKey` 重复提交时，仅当签名与公钥也和链上完全一致才幂等返回，否则拒绝，绝不静默忽略不一致。

**存证状态** — `PENDING`（待上链或已发送待确认，含超时结果未知）→ `EVIDENCED`（交易回执成功且链上回读的哈希/签名/公钥与本地一致）或 `FAILED`（明确失败，附失败原因与是否可重试标识）。超时结果未知进入后台对账，先查链确认，按有限次数退避自动重试；合约逻辑拒绝（revert）或冲突不自动重试。

**锚定（anchor）** — 某条存证实际写入某个具体合约地址并获链上确认的事实，其凭据包括锚定合约地址、群组、交易哈希与区块高度。把存证补写到新合约（重锚定）不修改旧合约上的历史数据，但须留痕旧锚定凭据。

**锚定合约地址（anchored contract address）** — 一份病历某版本存证实际所在、验真时必须前往查询的合约地址。读取和验真历史存证必须用它自身的锚定合约地址与群组，而不是当前全局配置的写入合约地址。_避免_：切换新合约后拿新地址去查全部旧存证导致历史证据断代。

**合约登记表（contract registry）** — 系统已部署存证合约的台账，记录合约名称、版本、地址、群组、链上字节码哈希及角色。角色分 `ACTIVE_WRITE`（当前唯一接收新存证的合约）、`READ_ONLY`（只承接历史存证查询与验真）和 `PREPARING`（已部署并完成初始化、尚未承接业务写入）。

**真实链上回执（real on-chain receipt）** — 满足 `MedicalRecordEvidence.isRealChainReceipt()` 的回执：状态为 `EVIDENCED`、交易哈希为 `0x` 开头的非占位值，且存证合约非 seed 占位值。seed 行的本地占位 marker 不是真实回执；列表、管理员元数据与验真响应都只能把它投影为 `PENDING`，不得带出 txHash / blockNumber / contractAddress / evidenceTime 或 `EVIDENCED`。

**代签（custodial signing）** — 医生私钥由平台加密保管、由平台代为签名。与"用户自持私钥"相对，法律意义上不等同于本人签署；掌握托管主密钥者在技术上具备代签能力。V2 合约通过写入账户白名单与医生公钥登记限制外部伪造，但不能消除平台内部托管代签的信任边界。本项目当前采用代签，见第 7.2 节。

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

## 指南问答与预置案例

**预置虚构案例（preset fictional case）** — 服务端预置、调用方只能按 `caseId` 选定的纯虚构问答案例。问题文本与证据内容由服务端固定持有，调用方不得传入或覆盖问题、URL、模型、请求头、证据或上下文。_避免_：把预置案例当作真实医学规范或真实患者问答。

**证据快照（preset evidence snapshot）** — 某个预置虚构案例在服务端绑定的不可变证据集合（固定 `documentId`、`fragmentId`、`title`、`version` 与片段原文）。与管理员可增停用的内存指南库隔离；模型返回的引用必须逐字落在该快照内才可通过核验，标题与版本一律由快照回填。证据文本本身不可变，但运行期可由服务端停用，问答只有在返回前复核 `enabled`、版本与启用代次均未变化时才生效。

**预置总超时预算（preset total timeout budget）** — 单次预置模型问答（含在队列中等待的时间与模型 HTTP 连接/读取时间）允许消耗的总时间上限，由 `GuidelineService`（默认 5000ms）与客户端 `GUIDELINE_PRESET_TOTAL_TIMEOUT_MS` 共同约束。超时后取消任务并关闭底层连接，返回 `MODEL_UNAVAILABLE` 且 `answer` 为空，不返回迟到或截断的回答。_避免_：只设单次 `readTimeout` 而不设总预算，让滴漏响应或排队无限拖延。

**预置并发与队列上限（bounded preset concurrency and queue）** — 服务端对同时进入模型调用的预置问答数（默认 4）及排队等待任务数（默认 8）设定的硬上限；超出「并发 + 队列」容量的请求不触达模型、立即以 `OVERLOADED` 拒绝，防止上游连接与线程无限堆积。_避免_：无界线程池或每次请求直接起新线程调用模型。

**过载拒绝（`OVERLOADED`）** — 预置问答因并发与队列已达上限而拒绝执行的状态，返回 `answer` 为空、`citations` 为空数组，与模型本身故障（`MODEL_UNAVAILABLE`）区分。

**预置外发开关（preset outbound switch）** — 服务端环境变量 `GUIDELINE_PRESET_OUTBOUND_ENABLED` 对预置案例模型外发的总开关，仅字面量 `true` 视为开启，缺省或任何其他值均为关闭。关闭或无有效服务端密钥时不发起任何网络连接，问答状态返回 `OUTBOUND_DISABLED`（`answer` 为空、`citations` 为空数组），不伪装成模型回答。

**受控 Factory 目的地（controlled Factory destination）** — 预置案例唯一允许的远程模型外发目标，固定为 `https://ai.factory.pub/v1/chat/completions`，不从环境变量读取目标覆盖值。仅测试与本机基线可另用回环 HTTP 地址（`127.0.0.1`、`localhost` 或 `[::1]`，路径精确为 `/v1/chat/completions`，端口 1..65535，无 userinfo、query、fragment、反斜杠或 `@`）；其余目标一律拒绝，且拒绝消息不回显目标或令牌。_避免_：把代码白名单当作网络出口策略；部署侧仍需默认拒绝并只放行该目的地。

**预置接口最小化审计（preset minimal audit）** — 对 `POST /medical/guidelines/qa/preset` 及其 Spring MVC 等价路径（含尾部斜杠、矩阵参数、编码分号）的每个请求生成 32 位十六进制 `X-Request-Id`，并在 `guideline.preset.audit` logger 只记录 `requestId`、状态类别与 `durationMs`。状态类别为 `SUCCESS`、`CLIENT_ERROR`、`SERVER_ERROR` 或业务状态（如 `OUTBOUND_DISABLED`、`INVALID_CITATION`）；不记录问题、答案、证据、`caseId`、请求体、异常消息、请求头或令牌。_避免_：用请求 URI 子串匹配、记录原始异常消息或把 HTTP 200 的业务拒绝记成成功。

## 项目与赛项

**训练基线系统** — 本项目现在的定位：一套能真实跑通存证闭环的既有系统，用来训练与演示能力，**不是参赛作品本体**（见假设 A6）。

**在线演示（online demo）** — 面向评委的公网试用部署：只开放 `demo_patient` / `demo_doctor` / `demo_admin` 三个虚构演示账号，关闭自助注册、验证码发送与找回密码，数据可由 seed 重置。公网入口只允许 HTTPS；natapp Free 的 HTTP-only 隧道只能作为显式启用的实验诊断，不得用于演示账号登录或发送凭证。起停见 `deploy/online-demo/RUNBOOK.md`。

**GZ036** — 全国职业院校技能大赛高职组「区块链技术应用」赛项代码。本次参赛为 2027 年 1 月省赛。

**职业素养（5 分）** — 赛项评分项之一，考现场规范、提交纪律、工位标识。

**群组（group）** — FISCO-BCOS 中相互隔离的一组节点与账本。赛项要求多群组组网，本项目目前为单群组。

**观察节点（observer）** — 只同步、不出块的节点。赛项模块一考核项，本项目未练过。

**WeBASE** — 赛项指定的链管理平台（1.5.5+），提供节点管理、合约 IDE、交易查询。本项目用 Java SDK 直连，**未使用 WeBASE**。

**Caliper** — 赛项指定的压测工具（0.2.0+）。本项目未接入。
