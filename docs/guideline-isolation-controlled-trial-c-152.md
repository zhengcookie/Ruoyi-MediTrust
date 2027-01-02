# C 阶段 #152 隔离认证与受控试运行：实现证据与获准环境操作手册

- 核验日期：2027-01-02（Asia/Shanghai）
- 分支：`feat/guideline-resilience-b`（本地工作树；离线控制提交 `c7df8ef`）
- 依据：[票 #152](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/152)、[普通问答模型接入计划](guideline-model-integration-plan.md) C 节、[隔离环境基线证据 #145](guideline-isolation-environment-evidence.md)
- 范围：本文件记录三部分。第一部分是离线代码控制、离线测试和操作手册（第 2.1–2.3、5 节）；第二部分是在维护者有限授权后，于本机临时隔离沙箱（新建 schema `meditrust_152_trial_20270102`、独立 Redis 16379、独立后端 18085、临时自签证书）首次执行真实登录、角色、患者拒绝、外发关闭与撤权验证，发现撤权失败并按停止条件中止（第 2.4 节）；第三部分是修复指南接口实时角色核验后补充自动化测试并在同一隔离沙箱复测撤权（第 2.5 节）。只在新建隔离 schema 上操作，未读写现有 `meditrust` 业务库，未使用现有 Redis 实例、区块链或现有证书/密钥；未提供 `FACTORY_API_KEY`，未开启真实外发，未调用真实 Factory，未验证代理/网关，未执行性能试运行。

## 1. 结论

离线可验证的外发控制、审计字段最小化和未认证/患者拒绝分类已经实现并有测试证据。2027-01-02 在获准的本机临时隔离沙箱首次真实服务验证中，未认证请求被拒（HTTP 200/响应体 `code=401`），真实医生账号登录且角色含 `doctor`，外发关闭时返回 `OUTBOUND_DISABLED`，患者调用被拒（`code=403`）；但停用医生用户后旧令牌仍被接受，按停止条件中止（2.4）。

随后按维护者指示修复了指南接口的撤权核验（`GuidelineSecurity` 每次实时查询数据库用户与角色状态，不再采信 Redis 中缓存的角色快照），补齐单元与集成测试后，在同一隔离沙箱用修复后的 jar 复测：取消角色分配、停用账号、停用医生角色三种撤权下，同一旧令牌均被拒绝（HTTP 200/响应体 `code=403`、审计 `status=CLIENT_ERROR`，且 Redis 缓存仍保留旧角色/正常状态未被清除），恢复后同一旧令牌恢复可用；患者拒绝与日志最小化检查也通过（8/8 项通过，见 2.5）。

- **#152 仍未完成，票保持开放。** 隔离沙箱内的认证与指南接口撤权已验证，但这不等同于生产环境认证验收：真实 Factory 调用与密钥注入（缺 `FACTORY_API_KEY`）、代理/网关不记正文（缺配置样本）、同负载性能基线与试运行（缺性能阈值）及人工审查均未执行，C 的真实环境验收框保持未勾选。
- 撤权修复范围仅覆盖指南接口（`GuidelineSecurity`）：旧令牌在 Redis 中并未被吊销，非指南接口的全局会话行为未改变。隔离沙箱的演示账号与临时密钥不被宣称为生产认证。
- 真实 Factory 调用与密钥注入、代理/网关不记录正文、人工审查和性能对比均未完成；性能阈值未确定前，不宣称性能通过。
- 本文件不是授权书；后续重跑仍须按第 4 节确认授权和环境边界。

## 2. 本轮离线实现与测试证据

### 2.1 外发默认拒绝、受控目的地与总开关

实现见 [`FactoryPresetModelClient.java`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/FactoryPresetModelClient.java)。

| 控制 | 代码事实 | 离线证据 | 尚不能证明 |
| --- | --- | --- | --- |
| 默认关闭外发 | 仅当环境变量 `GUIDELINE_PRESET_OUTBOUND_ENABLED` 精确为 `true` 才启用；服务端读取一次 | 审计测试 `disabledOutboundIsAuditedAsBusinessStatusWithoutSecretOrBody`：禁用时返回 `OUTBOUND_DISABLED`、审计无敏感内容且请求恰好委派到禁用客户端 1 次；零网络请求由 `FactoryPresetModelClientTest.defaultDisabledAndMissingOrUnsafeConfigMakeZeroNetworkRequests` 对本地 `HttpServer` 命中计数为 0 证明 | 未在真实服务进程验证重启后生效；未验证真实出网阻断 |
| 受控 Factory 目的地 | 生产构造使用固定 `DEFAULT_TARGET=https://ai.factory.pub/v1/chat/completions`，不读取目标覆盖环境变量；`isAllowedTarget` 仅允许该精确目标，或经 URI 校验的本机回环 HTTP（只接受 `127.0.0.1`/`localhost`/`[::1]`、路径精确为 `/v1/chat/completions`、无 userinfo/query/fragment、端口 1..65535、无反斜杠/`@`），供测试与本机基线使用；拒绝时异常消息不回显目标或令牌 | `FactoryPresetModelClientTest`（6 tests）：允许受控目标及合法回环，拒绝其他 HTTPS、userinfo、query、fragment、外部 HTTP、伪造主机、端口 0、回环非 `/v1/chat/completions` 路径/尾部斜杠/矩阵参数/编码路径、反斜杠，且错误不泄漏样例目标/令牌 | 未证明真实网络出口防火墙/代理只放行 Factory；未验证 DNS/TLS/重定向；代码校验不等于部署网络策略 |
| 密钥只在服务端 | `FactoryPresetModelClient.fromEnvironment()` 从服务端环境变量 `FACTORY_API_KEY` 读取；前端 API 仅发送 `{caseId}`；已检索前端源码无 `FACTORY_API_KEY` 引用 | 代码审查、前端 [`guideline.ts`](../ruoyi-web-vue3-ts/src/api/guideline.ts#L47-L49)；定向测试确认拒绝路径不泄漏服务端令牌样例 | 未在获准环境完成真实密钥注入/轮换演练；未验证代理、网关、浏览器扩展、日志聚合器不记录正文或请求头 |

实现不读取目标覆盖环境变量；仓库根目录未跟踪的 `factory-model-config.example.ps1` 未被代码或本手册引用，不构成配置依据。

### 2.2 审计最小化与拒绝分类

实现见 [`GuidelinePresetAuditFilter.java`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelinePresetAuditFilter.java)、[`GuidelineController.java`](../HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/GuidelineController.java)、[`GlobalExceptionHandler.java`](../HRIP_Backend_match/ruoyi-framework/src/main/java/com/ruoyi/framework/web/exception/GlobalExceptionHandler.java)、[`AuthenticationEntryPointImpl.java`](../HRIP_Backend_match/ruoyi-framework/src/main/java/com/ruoyi/framework/security/handle/AuthenticationEntryPointImpl.java)。

- 过滤器只作用于 `POST /medical/guidelines/qa/preset`；匹配前去除 context path、按 Spring MVC 规则解码一次、去除矩阵参数、折叠重复斜杠并忽略尾部斜杠，因此 `/preset/`、`/preset;x=1`、`/preset%3Bx=1` 等等价路径不会绕过审计与请求 ID。
- 每个预置请求生成 32 位十六进制请求 ID，通过 `X-Request-Id` 返回，并在 `guideline.preset.audit` logger 只记录：`requestId=<id> status=<类别> durationMs=<毫秒>`。不记录问题、答案、证据、`caseId`、请求体、异常消息、请求头或令牌。
- 状态来源：成功/业务流程状态写入 `BUSINESS_STATUS_ATTRIBUTE`（如 `SUCCESS`、`OUTBOUND_DISABLED`、`INVALID_CITATION`）；患者/角色拒绝、400、401 认证入口记为 `CLIENT_ERROR`；未处理异常/5xx 记为 `SERVER_ERROR`；未认证请求即使经 RuoYi 入口返回 HTTP 200 + 响应体 `code=401`，也由认证入口显式标记为 `CLIENT_ERROR`。
- 对预置端点，`GlobalExceptionHandler` 的权限拒绝/运行时/兜底异常分支不再输出带 URI 或异常消息的通用 `log.error`；所有响应已提交（`committedBody`）分支对预置端点也不记录 URI/异常消息；运行时/兜底异常对预置端点返回通用错误消息而不是 `e.getMessage()`，避免与审计行重复并泄漏正文。其他路径保持原有日志与响应行为。

离线测试（[`GuidelinePresetAuditFilterTest.java`](../HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelinePresetAuditFilterTest.java)）：8/8 通过。覆盖：

1. 医生成功：审计行严格匹配 `requestId=[0-9a-f]{32} status=SUCCESS durationMs=\d+`，响应头 `X-Request-Id` 与日志一致，不含虚构问题/答案/证据/令牌。
2. 外发关闭：状态为 `OUTBOUND_DISABLED`，审计无敏感内容，请求恰好委派到禁用客户端 1 次；该客户端的零网络行为由 `FactoryPresetModelClientTest` 单独证明。
3. 患者拒绝（403）与畸形请求体（400）：均记 `CLIENT_ERROR`，模型 0 次，响应与审计不泄漏问题、`caseId` 或虚构资料。
4. 当前安全上下文内将医生角色 `status` 从 `0` 改为 `1` 后，下一次调用被拒绝且模型 0 次。**仅模拟当前 principal 的角色状态检查，不是实际数据库/Redis 撤权验证。**
5. 在真实 `GlobalExceptionHandler` 下，患者被拒即使 HTTP 200/响应体 `code=403` 也记 `CLIENT_ERROR`，且通用异常 logger 无事件。
6. 未认证请求经真实 `AuthenticationEntryPointImpl` 返回 HTTP 200/响应体 `code=401` 时记 `CLIENT_ERROR`，不含异常消息中的令牌样例。
7. Spring MVC 等价路径 `/preset/` 与 `/preset;x=1` 仍命中接口、生成请求 ID、记 `SUCCESS` 并计数模型调用；编码分号 `/preset%3Bx=1` 直接验证过滤器归一化判定为预置请求。
8. 预置端点抛运行时异常时，真实 `GlobalExceptionHandler` 返回 HTTP 200/响应体 `code=500` 与通用错误消息，不回显异常中的敏感样例，不产生通用异常 logger 事件，并记 `SERVER_ERROR`。

### 2.3 认证机制事实与撤权修复范围

- 接口权限由 [`GuidelineSecurity.java`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineSecurity.java) 的 `hasRole(...)` 决定：主体必须是已认证 `LoginUser` 且关联 `SysUser`，随后每次请求实时查库——`SysUser` 存在且 `status='0'`、`delFlag='0'`，并且 `selectRolePermissionByUserId`（SQL 已过滤 `r.del_flag='0'`）返回的目标角色 `status='0'` 且 `roleKey` 匹配。查库异常时拒绝访问（fail closed，只输出不含 SQL 与令牌的 WARN）。
- 修复前（2.4 验证的版本）：角色直接取自 `LoginUser` 在 Redis 中缓存的 `roles` 快照，`TokenService` 不会随管理员停用用户/改角色而刷新该缓存，导致旧令牌仍可用。修复后：Redis 缓存仍存在也不采信其角色快照。
- 作用边界：实时查库只作用于 `GuidelineController` 上标注 `@PreAuthorize("@guidelineSecurity.hasRole(...)")` 的指南接口；不删除 Redis 中的 `login_tokens:*`，也不改变系统其他接口的全局会话逻辑。2.4 保留修复前失败证据，2.5 记录修复后复测。

### 2.4 获准隔离沙箱真实服务验证（2027-01-02，撤权失败并停止）

维护者授权在本机新建临时 schema、独立端口 Redis/后端，并按手册执行真实认证、撤权、受控 Factory、代理日志与性能验证；但未提供 `FACTORY_API_KEY`，且撤权失败触发停止条件，因此没有开启真实外发或发送真实 Factory 请求。

- 环境：本机 MySQL 8.0.37 上新建隔离 schema `meditrust_152_trial_20270102`（导入仓库迁移与虚构种子，未触碰其他库）；独立 Redis 监听 `127.0.0.1:16379`；从分支 HEAD `c7df8ef` 打包的隔离后端监听 `127.0.0.1:18085`；FISCO 配置指向本机端口 1 与临时目录中的一次性自签证书；`GUIDELINE_PRESET_OUTBOUND_ENABLED=false`，未设置 `FACTORY_API_KEY`；无代理/网关。
- 请求体仅使用预置虚构案例 `{"caseId":"blue-starflower-basic"}`；令牌仅保存在临时目录内存文件中，未写入本文件。

| 步骤 | 操作与真实结果 | 请求 ID | 预置审计日志 |
| --- | --- | --- | --- |
| 未认证 | 无令牌 `POST /medical/guidelines/qa/preset`：HTTP 200，响应体 `code=401`，认证失败 | `ccb7e8690f5f474a98fab57fd99d2bc4` | `status=CLIENT_ERROR durationMs=3` |
| 医生角色 | 真实登录响应 `code=200`、`roles=doctor`；管理员真实接口 `GET /system/user/authRole/900002` 显示 `doctor` 角色 `roleId=101`、`status=0`、`flag=true` | 无（登录与角色查询） | — |
| 医生调用（外发关闭） | 医生令牌调用预置接口：HTTP 200，响应体 `code=200`，`data.status=OUTBOUND_DISABLED`，无答案 | `8d06910f7f394fee82b6f7a9ff9454d9` | `status=OUTBOUND_DISABLED durationMs=31` |
| 患者拒绝 | 真实登录响应 `roles=patient`；患者令牌调用预置接口：HTTP 200，响应体 `code=403`，提示无权限 | `fe7a510acecb4c34a5367ae57d895c79` | `status=CLIENT_ERROR durationMs=11` |
| 撤权（失败） | 管理员真实接口 `PUT /system/user/changeStatus` 将医生用户 `userId=900002` 置为 `status=1`（响应 `code=200`，隔离库查询 `status=1`）；**随后用原医生令牌调用预置接口仍为 HTTP 200、响应体 `code=200`、`data.status=OUTBOUND_DISABLED`**；审计为成功业务状态而非拒绝 | `af74e40b44584784be1511e18709d654` | `status=OUTBOUND_DISABLED durationMs=3` |
| 撤权后新登录 | 停用期间医生重新登录：`code=400`，提示「用户已封禁，请联系管理员」，无令牌（说明数据库状态已变，但旧令牌缓存未失效） | 无 | — |
| 恢复 | 管理员接口将 `userId=900002` 恢复为 `status=0`（响应 `code=200`，隔离库查询 `status=0`） | 无 | — |

判定与处置（针对 2.4 当时版本）：

- **当时验收项 1 未通过：撤权失败。** 未认证、患者拒绝、医生角色和外发关闭可用；但停用用户后旧令牌仍通过 `guidelineSecurity.hasRole('doctor')` 进入业务并得到 `OUTBOUND_DISABLED`。原因与 2.3 所述一致：角色核验读取 Redis 中缓存的 `LoginUser.roles` 快照，用户/角色状态变更未刷新该缓存。该问题已在 2.5 修复并复测通过。
- 因触发停止条件，未开启 `GUIDELINE_PRESET_OUTBOUND_ENABLED`，未向 Factory 发送真实请求，未提交人工审查，未执行同负载性能测试；`FACTORY_API_KEY` 未注入，代理/网关配置未提供。
- 日志检查：四个预置请求的 `g.preset.audit` 行均只含 `requestId`、`status`、`durationMs`；在隔离后端日志中检索 `blue-starflower-basic`、`caseId`、`蓝星花`、三枚真实令牌及测试密码、`FACTORY_API_KEY` 字面量，计数均为 0。**但**同一控制台日志包含登录/管理查询产生的 MyBatis DEBUG SQL（与预置正文无关），且无代理/网关样本；因此只可认定预置审计行已满足最小字段要求，不能认定全链路日志/代理/网关已通过验收项 3。
- 收尾：已恢复隔离库医生用户为正常状态；已停止隔离后端与 Redis（端口 18085、16379 无监听）；临时令牌文件已删除，隔离后端日志保留在临时目录供复测；隔离 schema `meditrust_152_trial_20270102` 保留供复测，未触碰现有业务库、区块链、证书或密钥。

### 2.5 撤权修复与隔离沙箱复测（2027-01-02，复测通过 8/8）

修复内容：生产 `GuidelineSecurity(SysUserMapper, SysRoleMapper)` 改为每次请求实时查库核验账号状态与当前有效角色（不再读取 Redis 缓存的角色列表），查库异常时拒绝访问；新增/更新自动化测试：`GuidelineSecurityTest`（5 个用例，含查库异常拒绝）与 `GuidelineRevocationMvcTest`（4 个用例：停用账号、取消角色分配、停用角色/逻辑删除、恢复角色后同一缓存主体与同一令牌恢复可用，均配合真实本地 HTTP 模型计数桩验证撤权时 0 次模型调用）。

复测环境：同一隔离 schema `meditrust_152_trial_20270102`、独立 Redis `127.0.0.1:16379`（复测前 `FLUSHDB`）、从含修复的工作树执行 `mvn -o -B -pl ruoyi-admin -am clean package -DskipTests` 打包的 `ruoyi-admin.jar`（mtime `2027-01-02 20:40:00`）运行于 `127.0.0.1:18085`；`GUIDELINE_PRESET_OUTBOUND_ENABLED=false`，未注入 `FACTORY_API_KEY`。撤权与恢复全部通过管理员真实 API 执行，复测结束后恢复数据库正常状态并停止后端与 Redis（复测后 18085、16379 均无监听）。

| 步骤 | 真实操作与结果 | 请求 ID | 预置审计行内容 |
| --- | --- | --- | --- |
| 正常医生基线（外发关闭） | 医生令牌调用：HTTP 200，响应体 `code=200`、`data.status=OUTBOUND_DISABLED`（通过安全核验后进入业务，停在总开关） | `338a92b05533469bb712dc442e066568` | `status=OUTBOUND_DISABLED durationMs=165` |
| 取消角色分配后旧令牌 | 管理员 `PUT /system/role/authUser/cancel`（`userId=900002, roleId=101`）后 `sys_user_role` 计数为 0；同一旧令牌调用：响应体 `code=403`、无 `data`。**Redis `login_tokens:<uuid>` 仍存在，且缓存 JSON 仍含 `"roleKey":"doctor"`** | `5e7eb49b1c094f8ca4d79f4c6f9b48cb` | `status=CLIENT_ERROR durationMs=20` |
| 恢复角色分配 | 管理员 `PUT /system/role/authUser/selectAll?roleId=101&userIds=900002` 后计数为 1；同一旧令牌恢复 `code=200` / `OUTBOUND_DISABLED` | `cf99b84446954c37b46ce7877574106e` | `status=OUTBOUND_DISABLED durationMs=9` |
| 停用账号后旧令牌 | 管理员 `PUT /system/user/changeStatus` 置 `status=1`（库内为 1）；**Redis 缓存 key 仍存在且缓存 `status` 仍为 `'0'`**，同一旧令牌调用响应体 `code=403` | `68881bfd134746d5966d3cc59ed22405` | `status=CLIENT_ERROR durationMs=6` |
| 恢复账号 | 管理员恢复 `status=0` 后，同一旧令牌恢复 `code=200` / `OUTBOUND_DISABLED` | `098a685e8a4d4cc69a9a55ed212d5bcc` | `status=OUTBOUND_DISABLED durationMs=8` |
| 停用医生角色本身 | 管理员 `PUT /system/role/changeStatus` 将角色 101 置 `status=1` 后，医生旧令牌调用响应体 `code=403`（测后已恢复角色 `status=0`） | `eb8a85211a8e4129827c8c8da4bebb3b` | `status=CLIENT_ERROR durationMs=10` |
| 患者拒绝 | 患者 `demo_patient` 真实登录后调用预置接口：响应体 `code=403` | `f95ff40c1fe74b77a8922ae2fd82f3e8` | `status=CLIENT_ERROR durationMs=14` |
| 审计与泄漏检查 | 每次预置响应头 `X-Request-Id` 均为 32 位十六进制，并在对应请求日志增量中精确对应 **1 条**审计行，整行格式严格为 `requestId=<32hex> status=<大写下划线类别> durationMs=<整数>`；日志增量不含令牌原文、`Bearer `、`Authorization`、`caseId`、`blue-starflower`；整份后端日志不含三枚真实 JWT 原文 | — | 全部匹配 |

结论与边界：指南接口上的真实登录、医生角色、患者拒绝和三种撤权（取消角色分配、停用账号、停用角色）在隔离沙箱全部通过，且不是靠删除 Redis 缓存做到的。剩余限制见第 3 节；旧令牌在 Redis 中仍存在（只是指南接口不再采信其缓存权限），系统其他非指南接口未改为实时查库。

## 3. 尚未验证或未满足的验收项

| 验收项 | 当前状态 | 证据与缺口 |
| --- | --- | --- |
| 独立环境真实认证、医生角色、患者拒绝、撤权 | **隔离沙箱已通过（非生产认证证明）** | 2.5 修复后在隔离 schema + 独立 Redis/后端实测未认证、医生角色、患者拒绝、取消角色分配/停用账号/停用角色的旧令牌拒绝及恢复可用（8/8）；不将演示账号与临时密钥视为生产认证。生产部署环境的认证配置核验仍属部署验收。 |
| 出站默认拒绝、仅受控 Factory、密钥服务端安全注入 | **离线部分完成；真实开关关闭已验证，真实 Factory/密钥/出口未验证** | 隔离进程 `GUIDELINE_PRESET_OUTBOUND_ENABLED=false` 时医生调用返回 `OUTBOUND_DISABLED` 且无答案；未提供 `FACTORY_API_KEY`，未开启外发、未调用真实 Factory；真实密钥注入/轮换、开启/关闭往返、网络出口只放行 Factory 的证据仍缺。 |
| 代理及网关不记录正文 | **未核验** | 未提供代理/网关部署或配置样本；需管理方配置/抓包/脱敏日志证据，确认正文与认证头不进入访问日志、错误日志或 tracing。 |
| 仅记录请求 ID、状态类别、运行指标；保留总开关 | **预置审计行已核验；全链路未通过/未核验** | 2.4 与 2.5 的每次预置请求都精确产生 1 条 `requestId/status/durationMs` 审计行且通过泄漏断言；但后端控制台仍有登录/管理查询产生的其他日志（如 `sys-user`、`MEDICAL_AUDIT` 和 SQL 日志），且代理/网关与全链路日志未核验。 |
| 获准环境预置虚构案例调用真实服务并人工审查 | **未执行** | 外发关闭时预置调用仅返回 `OUTBOUND_DISABLED`；未开启真实外发、无 Factory 响应与引用核验结果，未提交人工审查。 |
| 同负载基线/试运行延迟、拒绝率、资源使用 | **未测** | 按约定留待维护者提供性能标准后执行；无真实试运行两轮数据，阈值未确定，不判定通过。 |

## 4. 获准环境操作手册（仅在另行授权后执行）

### G0. 授权与隔离前置

在执行任何启动或网络调用前，维护者须在票 #152 记录并确认：

- 授权范围与时间窗；负责认证、代理/网关、性能阈值和人工审查的责任人。
- 获准环境标识（主机/命名空间/集群/项目）及其网络边界；确认为独立测试环境，不是生产或现有业务库。
- 独立数据库、Redis、证书与密钥的归属；**不得复用或修改现有库、链、证书、密钥**。若无法证明隔离，停止。
- 测试账号（医生、患者、无权限/撤权对象）与角色分配方式，仅使用虚构账号数据。
- 受控 Factory 出站路径（固定 `https://ai.factory.pub/v1/chat/completions` 经批准的代理/出口）、允许的 DNS/TLS 路径、出口默认拒绝策略。
- 代理/网关日志配置由谁提供、如何验证不记录请求/响应正文与 `Authorization`；日志保留位置和脱敏方式。
- 性能基线/试运行的负载脚本、并发、时长、预热、资源采集工具，以及**预先写明的**延迟/拒绝率/资源阈值；阈值未定则只记录数据。

### G1. 启动与密钥注入（由部署平台执行，不在命令行或仓库中出现密钥）

1. 不要直接以仓库默认 `application.yml` / `application-druid.yml` 启动：默认配置指向本机 MySQL/Redis 和空密码占位。使用经审查的隔离部署配置/密钥管理，显式指向获准的独立 DB/Redis。
2. 服务端密钥仅通过批准的 secret 注入机制提供环境变量 `FACTORY_API_KEY`，不写入代码、镜像、配置文件、工单、聊天、前端或命令历史；不得在日志中打印环境变量。
3. 先以 `GUIDELINE_PRESET_OUTBOUND_ENABLED=false`（默认）启动，确认服务就绪且启动日志不含密钥；可选 `GUIDELINE_PRESET_TOTAL_TIMEOUT_MS` 使用批准值（默认 5000）。目标地址没有环境覆盖，固定为受控 Factory。
4. 确认实际生效的 DB/Redis 主机与获准环境清单一致（由部署审查完成，不输出凭据）。不一致则立即停止。
5. 代理/网关先按“不记录正文/请求头/响应体”的配置上线并留存配置快照；若只能记录正文，禁止进入试点。

### G2. 认证与角色验证（真实服务）

使用获准环境的浏览器或受控 API 客户端，**不要记录令牌到证据文件**。每次预置调用记录响应 `X-Request-Id`，并从服务端审计日志核对 `guideline.preset.audit` 对应行。

1. **未认证**：不带令牌 `POST /medical/guidelines/qa/preset`，体为 `{"caseId":"blue-starflower-basic"}`。期望被拒（RuoYi 可能 HTTP 200 + body `code=401`），审计 `status=CLIENT_ERROR`，无模型调用；响应不含令牌/配置/正文之外的内部信息。
2. **医生角色**：通过真实登录端点登录医生测试账号，核对登录响应 `roles` 含 `doctor`，并用管理员真实接口 `GET /system/user/authRole/{userId}` 核对 `doctor` 角色 `status=0` 且 `flag=true`（当前 `/getInfo` 是 BlockController 的医疗身份详情，不返回登录用户角色）；调用预置案例。根据开关预期得到 `SUCCESS`（开启且真实调用成功）或 `OUTBOUND_DISABLED`（关闭）。核对审计状态、请求 ID 和响应引用符合预置虚构资料。
3. **患者拒绝**：真实登录患者测试账号，调用同一接口。期望被拒（`code=403` 或 HTTP 403），审计 `CLIENT_ERROR`，模型/出站调用无新增；记录网关/模型侧调用计数作为旁证。
4. **撤权**：对已登录并成功调用过的医生账号执行批准流程中的角色/用户撤权（例如管理员禁用角色分配或用户），**先用原令牌重试同一预置调用**。验收要求：拒绝且模型 0 次、审计 `CLIENT_ERROR`。然后再验证重新登录也不能恢复权限。若旧令牌仍成功，记录失败并停止试点（机制与修复后实测样例见 2.3、2.5）；不得把此步骤降级为仅检查内存状态。
5. 任何未预期成功、响应泄漏内部信息或审计缺失，停止并保留请求 ID/时间戳供排查。

### G3. 外发开关与出站验证

1. 保持默认 `GUIDELINE_PRESET_OUTBOUND_ENABLED=false`，医生调用预置案例：响应 `OUTBOUND_DISABLED`，模型/Factory 侧调用计数不增加，审计状态为 `OUTBOUND_DISABLED`，仍返回 `X-Request-Id`。
2. 仅在批准时间窗内由部署平台将开关设为 `true` 并重启（当前实现启动时读取环境变量，热改环境变量不会自动生效），随后以预置虚构案例调用真实 Factory；记录调用时间、请求 ID、响应状态和引用核验结果。禁止发送自由文本、患者/个人/机密数据、额外请求头或上下文。
3. 出站策略验证：审查网络策略/代理仅允许到受控 Factory 的必要出口，其他目的地默认拒绝；若出现非受控目标、重定向到其他主机或 DNS/TLS 异常，立即停止并禁用开关。不要用生产 DNS 或证书试错。
4. 关闭开关重启后再次调用，确认回到 `OUTBOUND_DISABLED` 且无出网。

### G4. 密钥、正文与日志边界核验（人工审查）

- 检查浏览器网络面板/前端构建产物与所有 API 响应：无 `FACTORY_API_KEY`、无服务端密钥；前端只发送 `caseId`。
- 检查服务端、代理、网关、容器与日志聚合器样本：仅允许请求 ID、状态类别、运行指标；不得出现问题、证据、答案、密钥、令牌、可识别个人信息或请求/响应正文。**不得通过打印密钥或正文来测试泄漏。** 使用已知虚构标记做检索，只保存脱敏结果。
- 检查错误路径：未认证、患者拒绝、畸形请求、模型超时/错误。确认响应不回显密钥、目标凭据或内部堆栈，日志只出现审计行（或批准的最小操作指标）。
- 保存代理/网关配置或管理方书面证据，以及一段脱敏日志样本。任何正文/密钥/令牌落入日志均应停止试点并按事件流程处理/轮换密钥。

### G5. 同负载基线与试运行性能（仅在阈值预先确定后判定）

在同一获准隔离环境、同一部署规格、同一预置虚构负载下采集两轮（建议区分基线=外发关闭/既有演示路径，试运行=外发开启真实服务；若维护者另定基线，必须在记录中写明理由并保持负载一致）：

- 相同的预热、请求数、并发、持续时间和客户端位置；只使用预置虚构案例。
- 记录每轮：延迟 p50/p95/p99、成功/拒绝/超时/过载计数与拒绝率、吞吐、CPU/内存峰值、错误类别；如真实 Factory 有配额，记录模型侧用量但不记录正文。
- 将数据与**部署目标预先确定的阈值**对比；未确定阈值时只能报告“数据已采集，未判定通过”。
- 试运行期间若触发安全拒绝、撤权失败、日志泄漏或非受控出站，停止性能测试，不将性能数据作为通过依据。

### G6. 人工审查与收尾

提交给维护者的人工审查材料（全部脱敏）：环境标识与授权记录、提交 SHA、开关/配置说明、真实登录角色验证结果、患者拒绝与撤权前后请求 ID、Factory 调用次数与仅预置案例的证据、出口/代理/网关日志配置证据、脱敏审计样本、性能两轮原始数据与阈值、未通过/异常项。

人工审查通过后，才可逐项勾选票 #152 和计划 C 节；否则票保持开放并列出失败证据。

## 5. 本轮验证命令与结果

- 环境：Windows PowerShell，Maven `3.9.9`（`D:\tools\apache-maven-3.9.9\bin\mvn.cmd`），Java `11.0.2`，离线 `-o`。
- `FactoryPresetModelClientTest`：6 tests，0 failures，0 errors，`BUILD SUCCESS`。
- `GuidelinePresetAuditFilterTest`：8 tests，0 failures，0 errors，`BUILD SUCCESS`（在本轮撤权改动后包含于下述 24 项模块全量中通过）。
- 撤权修复定向测试：`GuidelineSecurityTest` 5 tests，`GuidelineRevocationMvcTest` 4 tests，全部通过。
- 全量验证：见下方“全量运行记录”。

### 全量运行记录

- `guideline-mvc-test` 模块全量（`mvn -o -B -f guideline-mvc-test/pom.xml test`，2027-01-02 修复后重跑）：**24 tests，0 failures，0 errors，0 skipped**，`BUILD SUCCESS`（含 `GuidelineRevocationMvcTest` 4/4、`GuidelinePresetAuditFilterTest` 8/8）。
- 后端 Maven reactor 全量（`mvn -o -B test`，workdir `HRIP_Backend_match`，2027-01-02 修复后重跑）：`BUILD SUCCESS`，退出码 0；Surefire XML 报告汇总 **460 tests，0 failures，0 errors，11 skipped**。该离线汇总不替代真实环境认证/出站/日志/性能验收。

## 6. 停止条件与回退

- 未获授权或环境隔离无法证明：不启动真实服务、不连接 DB/Redis/链/证书/真实 Factory。
- 开关默认关闭是回退手段：将 `GUIDELINE_PRESET_OUTBOUND_ENABLED` 设为 `false` 并重启，验证 `OUTBOUND_DISABLED` 与 0 出网。
- 发现未认证/患者/撤权后仍可调用、越界出站、密钥或正文进入任何日志/响应或代理网关有正文记录：立即停止试点和性能测试，保留审计请求 ID、时间、配置快照，按环境事件流程处理；修复并重新授权后再验证。
- 2027-01-02 的实际处置：因 2.4 的撤权失败按本条件停止首轮试点；随后按维护者指示仅修复撤权并复测（2.5，8/8 通过）。两轮均未开启真实 Factory 外发（真实 Factory、代理/网关和性能验证仍待维护者提供密钥、配置与性能标准）。当前隔离后端与 Redis 均已停止（端口 18085、16379 无监听），隔离库状态已恢复，验证结果明细保存在临时目录 `revocation-fix-verification-results.json`。
