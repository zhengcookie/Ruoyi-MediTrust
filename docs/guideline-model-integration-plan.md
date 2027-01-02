# 普通问答模型接入计划

目标是在不连接现有数据库或区块链的隔离环境中，将普通问答逐步接入模型。当前只允许服务端预置的虚构案例，不允许患者、个人或其他自由文本外发。以下 PR 标识是计划中的占位符，不是已创建的 PR；每项经审查后才能合并。

依赖顺序：PR #142 → A → B → C。每项从前一项合并后的目标分支开始；任何阶段未通过验收时，不进入下一阶段。

## A. 虚构案例和外发契约

> 状态（2027-01-01，#147 / PR #156）：A 已审查通过并合并入 `main`（merge commit `c631f80`）。详见 [预置虚构案例真实外发与本地性能基线](guideline-preset-outbound-baseline.md)。

- [x] 定义服务端预置案例 ID、不可变问题和证据快照。调用方不能提供自由文本、URL、模型、请求头或额外上下文。（`caseId=blue-starflower-basic`，`POST /medical/guidelines/qa/preset` 严格仅收 `caseId`）
- [x] 默认关闭外发。未知案例、无配置或校验失败时拒绝且不发网络请求。（`GUIDELINE_PRESET_OUTBOUND_ENABLED` 默认关闭返回 `OUTBOUND_DISABLED`；400 与拒绝路径实测 0 网络请求）
- [x] 范围：指南服务、模型边界、隔离测试及相应文档。
- [x] 单元与集成验证：用本机替身断言允许的案例仅发送预置字段；所有拒绝路径网络请求数为零。
- [x] 实际流程验证：在不连接现有数据库或链的隔离环境，通过问答接口运行预置虚构案例并核对返回引用；测试身份不代表生产认证。（本机双 socket 服务回环测试通过，身份仅为测试请求头；真实外部模型调用保持关闭未触发）
- [x] 性能验证：先在相同隔离环境记录现有演示接口的延迟和并发基线，再测改动；阈值由部署目标确定，未确定前不作为通过。

## B. 超时、并发和引用

> 状态（2027-01-01，#151）：B 分支 `feat/guideline-resilience-b`（基于 `main` `c631f80`）已完成本地代码实现与隔离/单元测试验证，同环境基线与改动后负载数据见 [B 阶段负载基线](guideline-resilience-b-baseline.md)；**B 的 PR 审查与合并尚未完成**，按顺序规则 B 验收合并前不进入 C。下列 `[x]` 仅表示对应开发/验证项已在本地完成。性能阈值未确定，不宣称「性能通过」。

- [x] 锁内获取证据快照，锁外请求模型；返回前复核文档启用状态与版本。禁止迟到响应在停用后生效。（普通 `ask` 锁内取快照锁外调模型、锁内复核 `enabled`/version/title；预置 `askPreset` 复核 `enabled`/version/启用代次 revision）
- [x] 对连接、总等待和并发设置限制。验证超时后底层连接与容量最终释放；当前独立演示的线程池不能证明这一点。（预置默认并发 4、队列 8 满即拒 `OVERLOADED`；总预算默认 5000ms 覆盖排队+执行，`future.cancel(true)` + 客户端按剩余预算收敛 `connect`/`read` 超时；裸 TCP EOF 与服务计数验证释放）
- [x] 严格校验响应结构、大小和引用的文档、版本、片段及精确原文。校验失败时不返回生成答案。（非文本/超长/空白字段与错误版本片段原文一律拒绝，非 SUCCESS 响应 `answer=null, citations=[]`）
- [x] 范围：指南服务、模型适配器、并发和引用测试。
- [x] 单元与集成验证：慢响应、并发耗尽后恢复、停用竞态、虚构引用和错误响应均有断言。（`GuidelineEvidenceLifecycleTest`、`GuidelinePresetConcurrencyTest`、`FactoryPresetModelSocketTimeoutTest`、`GuidelineStrictValidationTest`、`GuidelinePresetResilienceMvcTest` 及前端 Vitest 状态覆盖）
- [x] 实际流程验证：本地故障服务触发超时并恢复后，真实接口重新完成虚构案例。（隔离 MockMvc 打 3s 故障本机替身，超时恢复后 `POST /medical/guidelines/qa/preset` 重新返回 `SUCCESS` 与核验后的快照引用；不连接 DB/Redis/链）
- [x] 性能验证：测基线及同负载下的排队、延迟和资源上限；阈值由部署目标确定，未确定前不作为通过。

## C. 隔离认证与受控试运行

> 状态（2027-01-02，#152 更新）：**离线控制与测试完成；隔离沙箱首轮暴露撤权失败后已修复实时角色核验并复测通过（8/8）。票 #152 保持开放，除单元与集成验证框外其余验收框保持未勾选。** 已实现：外发默认关闭、仅受控 Factory 目标（测试用经校验的本机回环路径精确 `/v1/chat/completions`）白名单、预置接口最小化审计（请求 ID/状态类别/耗时），以及 `GuidelineSecurity` 每次实时查库核验账号与角色状态（不再依赖 Redis 缓存的角色快照，范围限指南接口）。测试：`FactoryPresetModelClientTest` 6/6、`GuidelinePresetAuditFilterTest` 8/8、`GuidelineSecurityTest` 5/5、`GuidelineRevocationMvcTest` 4/4；模块全量 24/24，后端 reactor 全量 460 tests / 0 failures / 0 errors / 11 skipped。隔离沙箱（新建 schema、独立 Redis/后端）修复后复测确认：正常医生可用，取消角色分配、停用账号、停用医生角色时同一旧令牌立即被拒（`code=403`、审计 `CLIENT_ERROR`，Redis 缓存未被删除仍有效但不被采信），恢复后可用，患者拒绝与审计日志最小化/无令牌泄漏均通过。真实 Factory 预置联调（2027-01-02 晚间，已注入 `FACTORY_API_KEY`）8 项检查通过 7 项（开关关闭零外发、未认证/患者/未知案例模型前拒绝、密钥与 JWT 日志/响应零泄漏、错误密钥安全失败均通过），并修复 JDK 默认 `User-Agent` 被 Cloudflare Error 1010 拦截的问题（改为显式 `Ruoyi-MediTrust-Guideline/1.0`）；但真实模型 `SUCCESS` 未达成：修复 UA 后上游 Factory 持续返回 HTTP 503 `model_not_found`（分组 `Codex-Plus` 下 `gpt-5.6-luna` 无可用渠道，该密钥仅放行 `gpt-5.6-luna`），随后按维护者指示将固定模型改为 `gpt-6-luna` 复测，当前密钥对 `gpt-6-luna` 返回 403 无访问权限（`gpt-5.6-luna` 仍为有权限但 503 无渠道）。详见 [真实 Factory 预置案例联调记录](guideline-real-factory-preset-test-152.md)。仍未完成：上游渠道恢复后的真实模型成功调用与人工审查、代理/网关不记正文（未提供配置）、同负载性能基线与试运行（未定性能阈值）；非指南接口的全局会话行为未改，旧令牌未在 Redis 吊销。详见 [C 阶段实现证据与获准环境操作手册](guideline-isolation-controlled-trial-c-152.md)。

- [ ] 在独立环境验证真实认证、医生角色、患者拒绝及撤权行为，不将测试身份当作生产认证。
- [ ] 出站默认拒绝，仅允许受控的 Factory 目的地；密钥由服务端安全注入，不进入前端、代码、日志或错误响应。验证代理及网关不记录正文。
- [ ] 只记录请求 ID、状态类别及运行指标，不记录问题、证据、答案、密钥或可识别信息。保留关闭外发的总开关。
- [ ] 范围：隔离运行配置、认证集成、外发控制、审计及操作文档。未经另行授权不连接或修改现有数据库、链和证书。
- [x] 单元与集成验证：未认证、患者、撤权、禁用开关、非法出站、日志泄漏均拒绝或不发生。（`GuidelineSecurityTest`、`GuidelineRevocationMvcTest`、`GuidelinePresetAuditFilterTest`、`FactoryPresetModelClientTest` 及指南 MVC 测试覆盖；真实环境验收仍见上方未勾选项）
- [ ] 实际流程验证：在获准的隔离环境中以预置虚构案例调用真实服务，检查角色、出口及不含正文的日志；提交人工审查。
- [ ] 性能验证：相同负载下记录基线和试运行的延迟、拒绝率及资源使用；阈值由部署目标确定，未确定前不作为通过。

本计划不授权真实患者、个人或机密数据外发。真实规范需先取得明确授权并记录版本和许可范围。引用字符串匹配不证明医学正确性，也不构成临床决策依据。
