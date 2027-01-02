# Issue #147（阶段 A：预置虚构案例的安全问答与外发契约）合并前安全准备

> 状态：**安全准备文档，不是 A 的实现，也不表示任何 A 验收项已通过。**
> 约束：维护者保留是否合并 PR #142 的决定权。PR #142 合并且获维护者确认前，不编写 A 的功能代码、不关闭 #147、不进入 B（#151）。

## 1. 前置门核实（2027-01-01）

- PR #142：状态 `OPEN`、`MERGEABLE`，头提交 `3ec6f74ef6379c4e40917e47e9248c5acbee32ea`。
- 头提交 CI：`后端单测`（job 164591709989）与 `前端门禁`（job 164591709677）均 `SUCCESS`。
- #147 AC5 原文：「PR #142 合并后实施；本阶段验收并合并后才进入 B。」
- `docs/guideline-model-integration-plan.md` 顺序：`PR #142 → A → B → C`，前一项未合并、未通过验收不得进入下一阶段。

## 2. 现状缝隙与第一性原理分析

基于当前 `3ec6f74` 源码与实测：

1. **入站契约过宽，且缺字段不是受控拒绝**：
   - `GuidelineController.java:15` 的 `QuestionRequest` 为 `{question, demo}`，Jackson 默认忽略未知字段，调用方可夹带 `url`、`model`、`headers`、`context` 等键而不报错（只是服务端目前不读取）。
   - `question` 为空时 `GuidelineService.java:148` 抛裸 `IllegalArgumentException`；在本次基线测量中，MockMvc 直接以 `NestedServletException` 抛出，而不是受控的 400 业务拒绝。A 不能把「未知字段忽略 + 裸异常」当作入站外发边界。
2. **现有问答证据来自可变管理库，不等于「不可变证据快照」**：
   - `GuidelineService.ask`（`:88-102`）按 `searchTerm(question)` 在可变 `documents` 集合里做子串检索，并把命中段落组装成 `evidence`。管理员后续新增、停用指南都会改变同一个问题对应的证据集合。
   - 引用核对在 `:114` 查 `documents.get(d.id)` 且要求 `current.enabled`，在 `:112` 要求 `quote` 包含 `query`。若预置案例走这条通用检索路径，预置证据会被可变库状态污染或失效。
   - **结论**：预置案例的证据快照应当直接定义在服务端固定目录中（固定 `documentId`、`title`、`version`、`fragmentId`、原文文本及段落 ID），问答时把这份不可变快照原样发给模型，并只针对这份快照核对引用，不查可变 `documents`。
3. **外发默认关闭与开关来源**：
   - 现状 `GuidelineService.ask(question, demo)`（`:80-86`）在 `demo=false` 且未传模型时直接返回 `MODEL_UNAVAILABLE`（`:103`），`demo=true` 时返回首条匹配原文并加「模拟模型回答」前缀（`:83`），`demo` 完全由调用方控制。预置路径不能让调用方通过 `demo` 或任何请求字段绕开服务端外发开关。
4. **锁与模型调用位置**：
   - `ask(question, model, demo)` 是 `synchronized`（`:88`），模型调用 `:105` 在锁内执行。按 `docs/guideline-model-integration-plan.md` 第 B 节，锁内取快照、锁外请求模型、并发上限与超时后资源释放属于 B（#151），A 不顺手改写通用 `/qa` 的并发语义；A 的预置路径基于不可变快照本身不依赖共享可变列表。
5. **可复用的本机替身测试模式**：
   - `FactoryFictionalDemo.java` 与 `FactoryFictionalDemoOfflineTest.java` 已有 `HttpServer` 本机回环替身、请求计数与请求体检查模式；A 的「网络请求数为零 / 只发送预置字段」证据应沿用这一模式，而不是 mock 掉 Java 网络类。

## 3. 建议的 A 契约设计（PR #142 合并后按此进入 TDD）

### 3.1 入站接口与字段边界（对应 AC1）

- 建议新增独立方法入口：`POST /medical/guidelines/qa/preset`，沿用 `@PreAuthorize("@guidelineSecurity.hasRole('doctor')")`，不改动旧 `/medical/guidelines/qa` 的行为，避免在 A 阶段破坏现有医生原型页。
- 请求体 DTO 仅含一个字段：`caseId`（`String`），并标注 `@JsonIgnoreProperties(ignoreUnknown = false)`（或等价 Jackson 配置/显式字段集合校验），格式限定 `[a-z0-9][a-z0-9-]{0,63}`。
- **任何额外字段一律 400**：包括 `question`、`demo`、`outbound`、`url`、`target`、`model`、`headers`、`context`、`evidence`、`temperature` 等。不存在「传了 `demo: true` 就能开外发」的后门。
- 对「不得提供请求头」的解释：指**调用方不得指定或影响外发 HTTP 请求头**（如上游 `Authorization`、自定义 `X-*` 头、Cookie）。调用方自身的入站登录凭证只用于本服务身份与角色判定，绝不转发给上游模型。
- 首批预置目录（纯虚构、代码内不可变，建议先 1 例最小闭环）：
  - `caseId`: `blue-starflower-basic`
  - `question`: `蓝星花是什么？`
  - 证据快照（不可变列表，固定 1 条文档/片段）：
    - `documentId`: `preset-blue-starflower-v1`
    - `title`: `虚构蓝星花`
    - `version`: `v1`
    - `fragmentId`: `paragraph-1`
    - 原文：`蓝星花是虚构世界中的一种蓝色花朵。`（与 `FactoryFictionalDemo.java:21-22` 现有虚构素材一致）

### 3.2 外发开关、目标与出站载荷白名单（对应 AC2）

- **默认关闭**：仅当服务端环境变量（建议 `GUIDELINE_PRESET_OUTBOUND_ENABLED`）精确等于 `"true"` 且服务端 `FACTORY_API_KEY` 非空且符合 `FactoryFictionalDemo.java:41` 的字符白名单时才允许外发。请求参数、请求头均不能改变这两个判定。
- **目标与模型固定于服务端**：生产目标固定为常量 `https://ai.factory.pub/v1/chat/completions`；模型固定为服务端常量（2027-01-02 按维护者指示由 `gpt-5.6-luna` 改为 `gpt-6-luna`；独立 CLI 演示 `FactoryFictionalDemo` 未改）。测试中的回环地址通过测试构造器注入服务实例，绝不从 HTTP 入参读取。
- **出站 JSON 白名单**：`model`、`temperature`（固定 `0`）、`messages`（固定 system 提示 + 固定 user JSON）。user JSON 内只含预置 `question` 与该案例快照的 `evidence: [{documentId, fragmentId, text}]`。出站请求头仅由服务端构造 `Content-Type`、`User-Agent`（固定 `Ruoyi-MediTrust-Guideline/1.0`）与 `Authorization: Bearer <服务端密钥>`；请求体上限沿用 8192 字节（`FactoryFictionalDemo.java:95`）。
- **校验失败拒绝且不返回生成答案**：复用并针对快照实现引用核对——返回必须是 `Status.SUCCESS`、非空 `answer`、非空 `citations`；每条 citation 的 `documentId`、`version`、`fragmentId` 必须匹配快照条目，`exactText` 必须是该片段原文的子串（版本/标题不由模型自报覆盖，统一回填快照值）。任一条不满足即返回 `INVALID_CITATION` 且不返回生成答案（`answer = null`、空 `citations`，沿用 `GuidelineService.java:126,132-134` 的拒绝结构）。所有模型调用异常/非 200/超时映射为 `MODEL_UNAVAILABLE` 且不返回生成答案。

### 3.3 建议的 HTTP 与状态映射（首个 TDD 红灯测试锁定）

| 场景 | 建议 HTTP 状态 | 响应/结果 | 预期替身网络请求数 |
| --- | --- | --- | --- |
| 未认证、匿名、patient 或 admin 角色 | 403 | 权限拒绝（测试 advice 映射 `AccessDeniedException` → 403） | 0 |
| 空 body、畸形 JSON、缺少 `caseId`、`caseId` 类型非字符串或格式非法 | 400 | 参数/反序列化错误（实施时核实 Spring `HttpMessageNotReadableException` 在隔离测试与真实 `GlobalExceptionHandler` 下的映射，统一为受控 400） | 0 |
| 携带任何额外字段（`question`/`url`/`model`/`headers`/`context` 等） | 400 | 同上 | 0 |
| `caseId` 格式合法但不在预置目录 | 400（或业务明确拒绝码，TDD 锁定一种） | 拒绝，非 `SUCCESS` | 0 |
| 外发开关未开/非 `true`，或服务端密钥缺失/非法 | 200 + `status="OUTBOUND_DISABLED"`（或 HTTP 503，见第 5 节待确认项） | `answer=null`、`citations=[]`，不伪装成模型已调用 | 0 |
| 允许路径但上游非 200、超时、响应非法 JSON/超大/结构错误 | 200 + `status="MODEL_UNAVAILABLE"` | `answer=null`、`citations=[]` | 1（仅该次允许请求） |
| 允许路径但引用不匹配快照 | 200 + `status="INVALID_CITATION"` | `answer=null`、`citations=[]` | 1 |
| 允许路径且引用全部通过快照核对 | 200 + `status="SUCCESS"` | 返回模型 `answer` + 快照回填的 `documentId/title/version/fragmentId/exactText` 引用 | 1 |

## 4. TDD 测试矩阵与验证计划（PR #142 合并后执行）

| #147 验收标准 | 测试接缝与测试类（计划名） | 关键断言（先写红灯测试） |
| --- | --- | --- |
| AC1 固定案例 ID、不可变问题与证据快照；禁止自由文本/URL/模型/请求头/额外上下文 | 单元：`PresetCaseCatalogTest`；MockMvc 集成：`GuidelinePresetMvcTest` | 目录返回视图不可修改；修改目录不影响快照；13 种走私字段参数化请求全部 400，且请求计数为 0；自定义 `X-Model-Override` 等入站头不出现在出站请求中 |
| AC2 未知案例、无配置、校验失败拒绝且网络数为 0；允许路径只发预置字段 | 本机回环 `HttpServer` 替身测试 `PresetOutboundContractTest`（模式参考 `FactoryFictionalDemoOfflineTest`） | 外发关闭、空 token、非法 token、未知 caseId、畸形 body、非 doctor 共 ≥8 类拒绝路径逐个断言 `requestCount.get() == 0`；允许路径断言恰好 1 次请求，捕获原始 body 逐字段与固定预置序列化结果比对，确认不含调用方标记字符串，`Authorization` 仅来自服务端注入值；篡改引用 4 种变体均不返回生成答案 |
| AC3 隔离接口端到端验证案例与引用，不连库/链，测试身份不代表生产认证 | 扩展 `guideline-mvc-test`（独立 Spring 上下文，无 DataSource/Redis 依赖）与 `ruoyi-web-vue3-ts/e2e/guideline-isolated.cjs`（或并列的预置隔离脚本） | MockMvc 全链路（真实 `GuidelineSecurity` + Controller + Service）验证 doctor 成功拿到 `preset-blue-starflower-v1`/`v1`/`paragraph-1`/精确原文；浏览器隔离桥注入测试身份运行预置案例，页面显示与快照一致的标题、版本、片段 ID 和原文；Playwright `context.route` 阻断一切非 `127.0.0.1` 流量并记录越界请求为 0；文档与测试输出显式注明测试身份不代表生产认证 |
| AC4 同环境记录延迟与并发基线；未确定部署阈值不宣称性能通过 | 固定测量脚本（本文件第 6 节基线脚本留存于测试目录） | A 实现后在同一机器、同一 JDK、同一并发档位（1/2/4/8）测预置接口（本机回环替身）延迟/吞吐，与本文件基线同表列出；只报告测量值，明确写「未确定部署阈值，不作性能通过结论」 |
| AC5 PR #142 合并后实施；本阶段验收并合并后才进入 B | 流程门 | 确认 PR #142 已合并且 #147 分支基于合并后目标分支创建；#147 全绿、审查完成并由维护者合并前，不触碰 #151（B） |

## 5. 待维护者确认的小决策（不阻塞合并前安全准备）

1. **是否合并 PR #142**：决定权在维护者。合并前保持 #147 仅处于安全准备状态。
2. **预置入口路径**：建议独立 `POST /medical/guidelines/qa/preset`（不动现有 `/qa` 页面行为）；若希望复用 `/medical/guidelines/qa` 并在其内部区分 `caseId` 模式，也可实现，但需额外处理 `question` 与 `caseId` 同时出现时的歧义拒绝。
3. **外发关闭的返回码表达**：建议 HTTP 200 + `status="OUTBOUND_DISABLED"`（与模型不可用 `MODEL_UNAVAILABLE` 区分，前端可明确提示「外发未开启」）；若希望统一用 HTTP 503 表示服务端拒绝外发，也可在首个 TDD 红灯测试中固定为 503。

## 6. 改动前同环境延迟与并发基线（实测）

- 测量时间：2027-01-01 22:29（Asia/Shanghai）
- 代码版本：`3ec6f74ef6379c4e40917e47e9248c5acbee32ea`（与 `e82b088` 的 Java 源码一致）
- 环境：Windows 10 (10.0)、Oracle JDK `11.0.2`、12 逻辑核；`mvn -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test` 构建出的真实 `GuidelineController` + `GuidelineService` + `GuidelineSecurity` + `@EnableGlobalMethodSecurity(prePostEnabled=true)` 上下文。
- 方法：MockMvc 进程内直接调用 `/medical/guidelines/qa`（doctor 身份在每个请求线程内设置并在请求后清理）。预导入 1 篇虚构文档（含 `Monitor diabetes carefully.`）。并发档位 `1 / 2 / 4 / 8`，每档先每线程 75 次预热（共 300 次），再测量共 4000 次请求（每线程 `4000/concurrency` 次）。**全程不连接数据库、Redis、区块链，不发任何外发网络请求。**
- 测量工具：临时基准类（不入库的草稿位于本地临时目录，A 实施时将该基准整理为仓库内可重复运行的测试/脚本）。

### 6.1 `demo=true`（命中演示路径，返回模拟模型原文引用）

| 并发线程数 | 样本数 | 吞吐 (req/s) | mean (ms) | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 4000 | 1926.6 | 0.518 | 0.409 | 1.200 | 1.672 | 7.934 |
| 2 | 4000 | 5163.1 | 0.384 | 0.361 | 0.622 | 0.835 | 5.448 |
| 4 | 4000 | 8979.9 | 0.440 | 0.387 | 0.628 | 2.120 | 8.992 |
| 8 | 4000 | 11539.7 | 0.683 | 0.578 | 1.070 | 3.099 | 11.040 |

### 6.2 `demo=false`（未配置模型，立即返回 `MODEL_UNAVAILABLE`）

| 并发线程数 | 样本数 | 吞吐 (req/s) | mean (ms) | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 4000 | 4790.3 | 0.208 | 0.160 | 0.458 | 0.751 | 8.890 |
| 2 | 4000 | 5425.0 | 0.366 | 0.318 | 0.579 | 1.437 | 12.795 |
| 4 | 4000 | 11240.7 | 0.319 | 0.275 | 0.550 | 1.699 | 5.182 |
| 8 | 4000 | 10221.4 | 0.755 | 0.608 | 1.448 | 3.926 | 16.844 |

### 6.3 基线解读与边界（不作性能通过结论）

- 这两条路径都不经过真实网络模型调用，所以毫秒级延迟只反映 **Web/安全/序列化/子串检索/引用核对** 的本机开销，**不能代表真实模型接口的延迟**。
- A 改动后应额外在同一环境对本机回环模型替身测预置接口延迟与吞吐，观察新增固定快照与出站校验的开销。
- 部署阈值尚未确定，以上数据仅作同环境基线记录，**不宣称任何性能指标通过**。

## 7. 安全与范围纪律

- 本准备阶段未修改任何生产或测试代码，未连接或修改现有数据库、区块链和证书。
- 未跟踪文件 `factory-model-config.example.ps1` 保持原样、不提交。
- A 不包含 B（#151）的锁外模型调用改造、慢响应/超时释放与并发上限，也不包含 C（#152）的真实生产认证与完整审计收口。
