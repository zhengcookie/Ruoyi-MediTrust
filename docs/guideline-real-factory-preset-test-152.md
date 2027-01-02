# #152 真实 Factory 预置案例联调记录（2027-01-02）

## 最新结论（2027-01-02 21:21，`gpt-6-luna` 已跑通）

- 密钥开通 `gpt-6-luna` 权限后，`gpt-6-luna` 真实预置测试 **8/8 全部通过**，且开启真模型下的撤权补测 **4/4 通过**，全程密钥与 JWT 泄漏为 0。验收判据第 1、2 条已在获准隔离环境获得完整证据（可勾选）；第 3 条（代理/网关不记正文）与第 5 条（同负载性能与阈值）仍未完成，票 #152 保持开放。（第 4 条人工审查已于 2027-01-02 21:24 经维护者确认通过并勾选。）详见文末「`gpt-6-luna` 复测通过与真模型撤权结果」。

## 首轮历史结论（`gpt-5.6-luna`，2027-01-02 早些时候）

在本机隔离环境（独立临时 schema `meditrust_152_trial_20270102`、独立 Redis 端口 16379、独立后端端口 18085、一次性自签 FISCO 证书，不触碰现有业务库/链/证书）下，使用维护者临时提供的 `FACTORY_API_KEY` 测试预置虚构案例 `blue-starflower-basic`：

- **8 项验收检查通过 7 项；真实模型返回成功（`SUCCESS`）未达成。**
- **密钥与令牌零泄漏**：开关两阶段后端完整日志、HTTP 响应、审计行均不含密钥或 JWT；错误密钥直连探针不返回模型答案也不回显密钥/上游错误正文。
- **边界与最小外发验证通过**：外发总开关关闭（即使注入真密钥）返回 `OUTBOUND_DISABLED`，Java 进程非回环外部 TCP 连接为 0；开关开启时未登录（`code=401`）、患者（`code=403`）、未知 `caseId`（HTTP 400 `code=400`）均在调用模型前被拒，审计记 `CLIENT_ERROR`，无外发连接。
- **发现并修复真实客户端缺陷（UA 被 Cloudflare 拦截）**：`FactoryPresetModelClient` 原先未设置 `User-Agent`，JDK 默认发送 `Java/11.0.2`，被目标站 Cloudflare 以 **HTTP 403 Error 1010（`browser_signature_banned`）** 拦截。现已固定发送 `User-Agent: Ruoyi-MediTrust-Guideline/1.0`（`FactoryPresetModelClient.USER_AGENT`），单元测试先红后绿（断言捕获请求头为显式 UA）。
- **真实模型 `SUCCESS` 未达成的外部根因（已隔离确认）**：修复 UA 后请求穿过 Cloudflare 到达 Factory 网关，但上游持续返回 **HTTP 503 `model_not_found`**：`No available channel for model gpt-5.6-luna under group Codex-Plus (distributor)`。
  - 后端通过接口共试 4 次（含间隔退避）：`wallMs` 1266 / 844 / 947 / 806，均返回 `MODEL_UNAVAILABLE`，审计分别记 `MODEL_UNAVAILABLE`（均带 `X-Request-Id` 与最小化审计行）。
  - 直连探针将客户端总超时放宽到 90s 仍约 2.8s 返回 `MODEL_UNAVAILABLE`，排除 5s 外层超时或网络超时因素。
  - 模型名核对：该密钥属于分组 `Codex-Plus`，仅放行 `gpt-5.6-luna`；探测其余 8 个模型名（`gpt-6-luna`、`gpt-5.5-luna`、`gpt-5.6`、`gpt-5`、`gpt-5.1-codex`、`gpt-5.2-codex`、`gpt-5-codex`、`gpt-4o-mini`）均返回 HTTP 403 `This token has no access to model ...`。因此代码保持固定模型 `gpt-5.6-luna` 不改（根目录未跟踪的 `factory-model-config.example.ps1` 中的 `gpt-6-luna` 与当前客户端及密钥权限均不符，未使用、未提交）。

## 自动化测试与构建记录

- `FactoryPresetModelClientTest` 6/6；`ruoyi-system` 模块测试 417 tests / 0 failures / 0 errors / 11 skipped。
- `guideline-mvc-test` 模块全量 24/24（含审计 `GuidelinePresetAuditFilterTest` 8/8、实时角色撤权 `GuidelineRevocationMvcTest` 4/4）。

## 复测前置条件（需密钥提供方/上游处理）

1. 恢复分组 `Codex-Plus` 下模型 `gpt-5.6-luna` 的可用上游渠道（或给密钥开通可用模型并同步客户端固定模型常量——需另行评审，不可私自换模型）。
2. 复跑隔离预置测试：确认至少一次 `SUCCESS`、引用原文校验通过（`data.citations` 非空且 `exactText` 为证据原文子串）、开关关闭零外发、日志与响应零密钥泄漏，并提交人工审查。
3. 代理/网关不记录正文核验：仍需提供代理/网关配置。
4. 同负载性能基线与试运行：仍需提供性能阈值标准；在阈值确定前不宣称性能通过。

## 追加：按维护者指示切换模型为 `gpt-6-luna`（2027-01-02）

- `FactoryPresetModelClient.MODEL` 与单测断言已改为 `gpt-6-luna`（独立 CLI 演示 `FactoryFictionalDemo` 未改）；`ruoyi-system` 测试 417 tests / 0 failures / 0 errors / 11 skipped，`clean package` 后隔离沙箱复测。
- 结果仍是 8 项检查通过 7 项、密钥/JWT 零泄漏，但真实模型未成功：
  - 后端 4 次预置调用均返回 `MODEL_UNAVAILABLE`（约 0.9–2.1s），直连长超时探针约 2.95s 同样 `MODEL_UNAVAILABLE`。
  - 上游精确原因：`gpt-6-luna` 返回 **HTTP 403** `This token has no access to model gpt-6-luna`（当前这把 `Codex-Plus` 密钥没有 `gpt-6-luna` 权限）。同一时刻对照 `gpt-5.6-luna` 仍返回 **HTTP 503** `No available channel ... under group Codex-Plus`（有权限、无渠道）。
- 二选一即可解除真实模型调用阻塞：
  1. 给当前密钥（或换一把密钥）开通 `gpt-6-luna` 访问权限；代码当前已固定为 `gpt-6-luna`，开通后可直接复测。
  2. 若继续使用 `gpt-5.6-luna`，需上游恢复 `gpt-5.6-luna` 渠道，并把模型常量改回 `gpt-5.6-luna`。

票 #152 保持开放；对应真实 Factory 预置案例验收项保持未勾选。密钥临时文件仅存于仓库外临时目录并已限制 ACL，未写入仓库、命令行参数、日志或票正文。
## `gpt-6-luna` 复测通过与真模型撤权结果（2027-01-02 21:21–21:22）

前置：维护者已为该密钥开通 `gpt-6-luna` 权限；代码固定模型为 `gpt-6-luna`（`035def6`），`User-Agent` 固定 `Ruoyi-MediTrust-Guideline/1.0`（`f6ea200`）。同一隔离沙箱（schema `meditrust_152_trial_20270102`、Redis 16379、后端 18085、自签临时证书）复测。

### 预置接口 8/8 全部通过
- 开关关闭（已注入密钥）：返回 `OUTBOUND_DISABLED`，审计 `OUTBOUND_DISABLED`，Java 进程非回环外部 TCP 连接为 `NONE`。
- 开关开启：未登录（body `code=401`）、患者（`code=403`）、未知 `caseId`（HTTP 400 / `code=400`）均在模型前拒绝、审计 `CLIENT_ERROR`、零外部连接。
- 真实模型预置案例 `blue-starflower-basic` 第 1 次调用即 `SUCCESS`：`bodyCode=200`，耗时 `3926 ms`，审计行精确为 `requestId=691bde2c11ee4403be8bdb156465d2d7 status=SUCCESS durationMs=3911`；模型答案与预置证据一致，服务端引用原文核对通过（`citations=1`，直连探针答案片段：「蓝星花是虚构世界中的一种蓝色花朵。」）。
- 错误密钥直连探针：安全失败（非 `SUCCESS`），不返回模型答案，不回显错误密钥或上游错误正文。
- 完整后端两阶段日志与全部响应中密钥出现次数为 `0`、医生/患者 JWT 出现次数为 `0`；预置请求无通用 `请求地址` 异常日志。

### 真模型开启状态下的认证与撤权补测（4/4 通过）
- 真实医生登录后调 `gpt-6-luna`：`SUCCESS`（`3276 ms`，`requestId=dceed2e83d494c3dbb5eaf1119449571 status=SUCCESS durationMs=3249`）。
- 管理员 API 取消医生角色分配后，同一旧令牌：响应体 `code=403`、`data` 为空，审计 `requestId=49cd14ca8c844469854dd8eec5e09592 status=CLIENT_ERROR durationMs=14`（本地拒绝，未触达模型）。
- 管理员恢复角色后，同一旧令牌再次 `SUCCESS`（`2961 ms`）。
- 管理员 API 停用医生账号后，同一旧令牌：响应体 `code=403`、审计 `requestId=db3c515297024f2d82bf217196f0aef5 status=CLIENT_ERROR durationMs=14`（本地拒绝，未触达模型）。
- 测试后已恢复隔离库账号/角色正常状态、停止后端与 Redis（18085/16379 无监听），完整日志无密钥和 JWT。

### 剩余项状态更新（2027-01-02）
- ~~AC3：代理/网关不记录正文的核验~~：**已核验并勾选（4/5）**，见下节「AC3 核验结论」。
- ~~AC4：预置虚构案例真实调用的人工审查~~：**已于 2027-01-02 21:24 由维护者在本会话确认审查通过**（票 #152 第 4 条验收已勾选）。
- AC5：阈值标准已由维护者确认采用建议值（见下节），待重新提供临时密钥后执行同负载基线与试运行实测，票保持开放直至 AC5 有结论。
- 非指南接口的全局会话令牌吊销未改动（本次撤权核验范围限指南接口）。

## AC3 核验结论与 AC5 约定阈值（2027-01-02）

### AC3（已勾选）
- **代理与网关**：维护者确认本次验收目标为情况 B——客户端直连 Spring Boot 后端，不经 Nginx 或 API 网关反向代理，不存在代理层记录正文的环节。补充核查仓库 `deploy/online-demo/nginx/meditrust-online-demo.conf`（仅用于 online-demo 部署，非本次链路）：也未配置 `$request_body` 等正文日志格式。后端未配置 access log 或 `CommonsRequestLoggingFilter`。
- **密钥注入与泄漏面**：密钥仅通过服务端环境变量 `FACTORY_API_KEY` 注入，前端代码无引用；两轮真实运行完整后端日志、响应体与错误响应中密钥与 JWT 出现次数均为 `0`；上游非 200 不读取、不回显上游错误正文。
- **日志字段最小化**：预置端点审计格式严格为 `requestId=<32hex> status=<STATUS> durationMs=<n>`（只含请求 ID、状态类别与运行耗时指标）；预置路径未认证、权限拒绝、运行时/兜底异常和 `committedBody` 分支均不再输出带 URI 或异常消息的通用日志；实测每请求精确 1 条合规审计行，额外通用异常日志 `0` 条。

### AC5 约定阈值与测试方法（维护者 2027-01-02 确认「按这个来」）
- **负载**：并发 `2` 个请求，每阶段计量 **20** 次预置虚构案例请求（正式计量前每阶段预热 2 次，不计入统计）。
- **基线**：`GUIDELINE_PRESET_OUTBOUND_ENABLED=false`（其余环境含密钥注入方式一致）跑同负载 20 次。
- **试运行**：`GUIDELINE_PRESET_OUTBOUND_ENABLED=true` 调用真实 `gpt-6-luna` 跑同负载 20 次。
- **及格线**：试运行成功响应 **p95 延迟 ≤ 5000 ms**（nearest-rank `ceil(0.95*N)`）；**非 SUCCESS 比例（失败/拒绝率）≤ 10%**（20 次中至多 2 次非 SUCCESS）。
- **记录项**：两阶段全量延迟（min/p50/p95/max/mean）、成功响应延迟、状态分布与失败率、端到端吞吐；Java 进程 CPU（0.5s 采样）与常驻内存峰值/均值；每请求精确一条审计日志与日志/响应密钥零泄漏。
- **执行说明**：正式连跑前脚本自检通过；密钥重新写入后已于 2027-01-02 21:52 完成同负载连跑，实测结果见下节。

## AC5 同负载性能基线与试运行实测结果（2027-01-02 21:52，实测通过）

- **环境**：隔离沙箱（独立 schema `meditrust_152_trial_20270102`、独立 Redis 16379、独立后端 18085、一次性自签证书）；Java 11（`jdk-11.0.2`）；代码提交 `035def6`（模型 `gpt-6-luna`，外层预置总超时保持默认 `5000 ms` 未改配置放宽）。密钥仅通过子进程环境变量 `FACTORY_API_KEY` 注入（两阶段均注入同一密钥，唯一差异为 `GUIDELINE_PRESET_OUTBOUND_ENABLED` 开关 `false` vs `true`）。
- **负载**：两阶段均先预热 2 次（不计入统计），随后固定并发 `2` 计量 `20` 次预置虚构案例 `blue-starflower-basic` 请求；进程内延迟统计不含任何测后 sleep；分位数采用 nearest-rank `ceil(q*N)`。

| 指标 | 基线（外发开关关闭） | 试运行（真实 `gpt-6-luna`） |
| --- | --- | --- |
| 请求结果分布 | `OUTBOUND_DISABLED` 20/20（开关关闭按设计本地拒绝） | **`SUCCESS` 20/20**（另有预热 2/2 `SUCCESS`） |
| 非 SUCCESS 比例（失败/拒绝率） | 20/20 = 100%（本地开关拒绝，非模型失败） | **0%（0/20）**，上限 10%（≤2/20）→ **通过** |
| 全部请求延迟 min / p50 / p95 / max / mean | 10 / 31 / 56 / 66 / 31.0 ms | **2253 / 2421 / 3579 / 3752 / 2712.8 ms** |
| 成功响应 p95 | 无（基线不外发，不适用） | **3579 ms ≤ 5000 ms → 通过** |
| 阶段计量总耗时 / 吞吐 | 343 ms / 58.31 req/s | 27,856 ms / 0.718 req/s |
| CPU（占整机逻辑核总和，0.5s 采样） | 均值 0.0%、峰值 0.0%（阶段仅 343ms，1 个样本） | 均值 0.5%、峰值 3.38%（55 个样本） |
| Java 常驻内存（RSS）均值 / 峰值 | 497.4 MB / 497.4 MB（阶段极短仅 1 个样本） | 583.8 MB / 597.7 MB |
| 线程数峰值 | 181 | 187 |
| 审计合规（每请求精确 1 条 `requestId/status/durationMs`） | 20/20 | 20/20 |
| 密钥 / JWT 在阶段日志中出现次数 | 0 / 0 | 0 / 0 |
| 预置请求通用异常日志 `请求地址` 行数 | 0 | 0 |

- **AC5 判定：通过。** 维护者预先确认的阈值（成功响应 p95 ≤ 5000 ms、非 SUCCESS 比例 ≤ 10%）均满足；基线与试运行延迟、失败率/拒绝率与资源占用已同负载记录。说明：基线关闭外发时所有请求在模型前本地返回 `OUTBOUND_DISABLED`（耗时约 31ms），其作用是不调用模型的对照基线，因此其非 SUCCESS 比例 100% 属预期开关行为；试运行自身的非 SUCCESS 率为 0%。基线阶段极短（343ms），CPU/内存仅 1 个采样点，资源对比主要反映内存基线（约 497MB）与试运行增量（RSS 峰值约 598MB，约 +100MB 含 JIT 与线程增长）。
- **收尾**：测试后已恢复隔离库医生账号与角色状态、停止后端与 Redis（18085、16379 均无监听）；仓库未跟踪的 `factory-model-config.example.ps1` 未使用、未提交；临时密钥文件 `factory_api_key.secret` 权限限当前用户且除该文件外临时目录无其它文件含密钥。
