# #152 真实 Factory 预置案例联调记录（2027-01-02）

## 结论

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