# 预置虚构案例真实外发与本地性能基线（工单 A / #147）

> 本文记录 Issue #147（路径 A 子票 A）交付的接口契约、安全边界、离线验证与本地机器性能基线。**本地基线不等于部署环境性能指标，本文不设定部署环境性能阈值**（部署阈值留待后续 B/C 与部署环境评估）。本文也不表示原 T1/T2 阶段已整体验收：真实上游模型（`ai.factory.pub`）在本机离线测试中保持禁用（0 外发），真实外部模型的端到端联调与配额/成本确认仍需维护者显式开启并提供有效凭据后另行验证。

## 1. 接口与契约

- **路径与方法**：`POST /medical/guidelines/qa/preset`
- **权限**：`@PreAuthorize("@guidelineSecurity.hasRole('doctor')")`
  - 未登录/匿名、`patient`、`admin`（单独 `admin` 角色）一律 403；`doctor`（且角色 `status="0"`）放行。与既有 `/qa` 一致，权限按当前请求角色 key 精确判断。
- **请求体**：JSON 对象，**只允许且必须恰好包含一个字段** `caseId`（字符串，格式须匹配 `[a-z0-9][a-z0-9-]{0,63}` 且存在于服务端目录）：
  ```json
  {"caseId":"blue-starflower-basic"}
  ```
- **400 校验拒绝的精确实现与真实异常处理器实测**：控制器 `@RequestBody(required=false) String rawBody` 在方法内部用 Jackson 解析 JSON（不交给 Spring 预先反序列化 `JsonNode`），校验失败直接返回 `ResponseEntity.status(400).body(AjaxResult.error(400, ...))`。
  - 这样刻意绕开了 RuoYi 真实 `GlobalExceptionHandler`（`ruoyi-framework/.../GlobalExceptionHandler.java:122-131`）把 `ResponseStatusException` 和 `HttpMessageNotReadableException` 当作 `RuntimeException` 吞成 **HTTP 200 + `code=500` + `log.error` 堆栈日志** 的行为。
  - 已在隔离测试中引入**真实 `GlobalExceptionHandler`**（`@Import(com.ruoyi.framework.web.exception.GlobalExceptionHandler.class)`）实测验证：畸形 JSON、空 body、非对象、额外字段、未知 `caseId` 一律返回 **HTTP 400 且 body `code=400`**，响应体不含 `HttpMessageNotReadable` / `JsonParse` 等内部异常信息，且模型 stub 收到 **0 请求**。未修改全局 `GlobalExceptionHandler`，不影响其它接口。
  - 控制器在拿到 `caseId` 后再次检查目录存在性，非法/未知 `caseId` 在进入 `GuidelineService.askPreset` 前拒绝（服务层对未知 `caseId` 同样抛 `IllegalArgumentException` 防御，且不会调用模型）。
- **角色权限拒绝的 HTTP 状态**：`@PreAuthorize("@guidelineSecurity.hasRole('doctor')")` 拒绝时抛 `AccessDeniedException`。
  - 在隔离测试的 `Denied` advice 下映射为 **HTTP 403**；在**生产真实的 `GlobalExceptionHandler`**（`GlobalExceptionHandler.java:46-56`）下与 RuoYi 全站其它受 `@PreAuthorize` 保护的接口完全一致，返回 **HTTP 200 + body `code=403`（`msg="没有权限，请联系管理员授权"`）**。两种处理器下均已在测试中实测拒绝且模型调用次数为 **0**（测试身份不代表生产认证）。
- **成功响应**（`AjaxResult`，`data` 为 `GuidelineService.Answer`）：
  - `status = "SUCCESS"`，`demo = false`（真实模型输出，不标 `demo=true`）。
  - `answer` 前缀固定为 `"仅验证原文字符串匹配，不证明医学充分性；不构成医疗建议。\n"`，后接模型回答文本。
  - `citations` 每条字段完全取自服务端证据快照：`documentId`、`title`、`version`、`fragmentId`、`exactText`（且 `quote` 由 `GuidelineService.Citation` 构造器同步设为 `exactText`）。调用方/模型无法伪造标题或版本：`FactoryPresetModelClient.parseEnvelope` 会把模型若返回的 `title`/`version` 透传进 `Citation`，`GuidelineService.askPreset` 对非空 `title`/`version` 要求与快照**完全一致**（不一致即整条 `INVALID_CITATION` 拒绝、`answer=null`）；模型省略时由快照回填。已在 `GuidelinePresetServiceTest` 新增用例实测伪造 `title`/`version` 被拒。
- **外发关闭 / 无有效配置**（默认状态）：
  - 当 `GUIDELINE_PRESET_OUTBOUND_ENABLED` 不是字面量 `"true"`，或 `FACTORY_API_KEY` 为空/含非法 token 字符时：
  - **在打开任何网络连接之前**抛出 `PresetOutboundDisabledException` 并返回 `status = "OUTBOUND_DISABLED"`，`answer = null`，`citations = []`，`demo = false`，HTTP 状态仍为业务 200（与既有 `MODEL_UNAVAILABLE` 业务状态风格一致，不伪装成模型回答）。

## 2. 固定案例与证据快照

当前服务端目录 `PresetCaseCatalog` 只提供一个预置虚构案例：

| 字段 | 固定值 |
| --- | --- |
| `caseId` | `blue-starflower-basic` |
| `question` | `蓝星花是什么？` |
| `evidence` 大小 | 1（`List` 不可修改） |
| `documentId` | `preset-blue-starflower-v1` |
| `title` | `虚构蓝星花` |
| `version` | `v1` |
| 片段 `fragmentId` | `paragraph-1` |
| 片段 `text` | `蓝星花是虚构世界中的一种蓝色花朵。` |

- 快照内容硬编码在服务端 `PresetCaseCatalog` 静态初始化块中，构造 `GuidelinePresetCase` 时做防御性拷贝并用 `Collections.unmodifiableList` 包装，片段列表本身也是 `GuidelineService` 内部的固定单元素不可变列表。
- **与管理员内存文档库隔离**：`GuidelineService.askPreset` 不读取、不搜索、不修改 `documents`（管理员 `add`/`disable`/导入其他同名不同内容文档均不影响预置问答），因此 `askPreset` **没有使用 `synchronized`**，不受 `ask(...)` 方法锁竞争影响。
- 旧无编号测试名 `blue-starflower` 在目录中**不存在**（`PresetCaseCatalog.find("blue-starflower") == null`）。代码中原有 `FactoryFictionalDemo` 未被改动或删除。

## 3. 外发客户端边界（`FactoryPresetModelClient`）

- **环境变量**：`GUIDELINE_PRESET_OUTBOUND_ENABLED`（仅 `"true"` 开启）、`FACTORY_API_KEY`（仅服务端持有，绝不进请求体或返回体）。
- **目标地址**：固定常量 `https://ai.factory.pub/v1/chat/completions`（`DEFAULT_TARGET`）。`fromEnvironment()` 不允许环境变量覆盖 URL。
- **可注入目标白名单（仅供本机回环测试/本地 stub）**：构造函数虽支持传入 `target` 以便测试指向本机 stub，但严格限制为 `https://` 或 `http://127.0.0.1:` / `http://localhost:` / `http://[::1]:`；`http://evil...` 等非回环明文 HTTP 直接抛 `IllegalArgumentException`（防 token 经明文 HTTP 外泄）。
- **请求外发内容**：
  - Header：`Content-Type: application/json; charset=UTF-8`、`Authorization: Bearer <FACTORY_API_KEY>`；固定长度流式发送，禁止跟随重定向（`setInstanceFollowRedirects(false)`）。
  - Body 仅含 `model="gpt-5.6-luna"`、`temperature=0`、`messages=[system, user]`，其中 `user.content` 是 JSON 字符串 `{question: <固定问题>, evidence: [{documentId, fragmentId, text}]}`，数据只来自预置案例快照。
  - 限制：请求 JSON ≤ 8192 字节；响应读取 ≤ 32768 字节；连接超时 5000ms、读超时 10000ms（测试可注入更短超时）。
- **上游响应与失败处理**：解析 `choices[0].message.content`（须为 JSON 字符串，≤16000 字符），解析其中 `answer`（字符串，≤8000 字符）和 `citations`（数组，1..20 条；每项须含字符串 `documentId`、`fragmentId`、`exactText`）。非 200、非法 JSON、字段缺失、超时或网络异常均归一为 `MODEL_UNAVAILABLE`（或伪造引用时 `INVALID_CITATION`），不泄漏上游堆栈或异常消息。
- **客户端生命周期与目标固定性**：生产 Spring 通过 `@Autowired GuidelineController(GuidelineService)` 构造器在启动时创建一次 `FactoryPresetModelClient.fromEnvironment()`（单例复用，不是每请求新建），URL 恒为常量 `DEFAULT_TARGET`，模型恒为常量 `"gpt-5.6-luna"`（与既有 `FactoryFictionalDemo` 一致，不接受调用方或环境变量改模型名）。仅测试通过 `GuidelineController(GuidelineService, PresetModelClient)` 构造器注入指向本机回环 stub 的客户端。普通 `/medical/guidelines/qa` 代码路径与 `f7860d2` 完全一致，仍调用 `guidelines.ask(request.question, request.demo)`，**不接触预置模型客户端、不外发自由文本**。

## 4. 离线测试证据（不触网、不动数据库/Redis/链）

运行环境：Windows 10、Oracle JDK 11.0.2、Maven 3.9.9（离线 `-o`），全部测试只用内存对象与本机 `127.0.0.1` 临时端口。

### 4.1 单元测试（`ruoyi-system`）

命令（工作目录 `HRIP_Backend_match/`）：

```powershell
D:\tools\apache-maven-3.9.9\bin\mvn.cmd -o -pl ruoyi-system -am '-Dtest=GuidelineServiceTest,GuidelineSecurityTest,GuidelinePresetServiceTest,FactoryPresetModelClientTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

覆盖：

  - `GuidelinePresetServiceTest`（6 测）：
  - 快照字段固定、不可变（修改 `evidence`/`fragments` 抛 `UnsupportedOperationException`），旧名 `blue-starflower` 不存在。
  - 管理员库中放入同名不同内容/伪造证据，预置问答仍只用快照证据；成功前缀、`demo=false`、引用回填快照标题/版本均通过。
  - 客户端收到预置案例的固定问题，管理员文档库内容不被混入。
  - 伪造引用（片段不在快照 / quote 非片段原文子串 / documentId 不在快照 / 模型伪造 version）→ 全部 `INVALID_CITATION` 且 `answer=null`。
  - `client` 抛 `PresetOutboundDisabledException` 或 `client == null` → `OUTBOUND_DISABLED`（`answer=null`、`citations=[]`）；其它异常/非 SUCCESS → `MODEL_UNAVAILABLE`。
- `FactoryPresetModelClientTest`（5 测，本机 loopback `HttpServer` 记录真实请求计数）：
  - 开关关闭、无 key、非法 key → 抛 `PresetOutboundDisabledException`，**本地 HTTP 服务收到 0 个请求**。
  - 开启后 `caseId` 对应请求体只含固定问题与快照 `documentId/fragmentId/text`（无管理员导入的干扰文档），Header 含 `Authorization: Bearer <key>`，返回成功引用由服务核验通过。
  - 上游非 200、坏 JSON、缺 `citations`、超时 → `MODEL_UNAVAILABLE`。
  - 非回环非 HTTPS 的 target 构造被拒绝（抛 `IllegalArgumentException`）。

### 4.2 独立 MVC 与真实 socket HTTP 闭环（`guideline-mvc-test`）

命令（工作目录仓库根目录）：

```powershell
D:\tools\apache-maven-3.9.9\bin\mvn.cmd -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test
```

最近一次结果（审查修复后）：**7 个测试全部通过，0 失败 0 错误**（`GuidelineMvcTest` 1、`GuidelinePresetMvcTest` 5、`GuidelinePresetHttpE2ETest` 1）；`ruoyi-system` 指定单测 18 个全部通过（`GuidelinePresetServiceTest` 6、`FactoryPresetModelClientTest` 5、`GuidelineServiceTest` 6、`GuidelineSecurityTest` 1，另 `FactoryFictionalDemoJUnitTest` 也通过）。覆盖：

- 角色矩阵：匿名 403、`patient` 403、单独 `admin` 403、`doctor` 200（非 `doctor` 拒绝时模型调用次数为 0）。
- 严格参数白名单：额外传 `question/url/model/evidence/headers/context/messages/prompt`、仅有 `{"foo":"bar"}` 等单字段非 `caseId` 对象、未知 `caseId`（含 `blue-starflower`）、非对象或空 body、畸形 JSON 均 **400** 且模型调用次数为 0；在引入真实 `GlobalExceptionHandler` 的上下文中同样验证 HTTP 400（未被吞成 200/code 500）与角色拒绝 body `code=403`，模型调用次数仍为 0。仅 `{"caseId":"blue-starflower-basic"}` 到达模型 seam。
- 外发默认关闭：完整 MVC 下返回 `OUTBOUND_DISABLED`、`answer` 为空、`citations` 空数组，且本机 stub 模型服务 **0 请求**。
- 真实 socket HTTP 端到端（`GuidelinePresetHttpE2ETest`）：启动两个独立 loopback TCP 端口（模拟 API 服务与模型服务），经真实 HTTP socket 调用：401/403（无 `X-Test-Role`、patient、admin）、200 SUCCESS（精确引用字段核对、模型服务恰好收到 1 个请求且只携带固定证据）、伪造引用 `INVALID_CITATION`、默认关闭 `OUTBOUND_DISABLED`（模型服务计数无增长）。**未连接任何外部域名、数据库、Redis 或区块链。**

### 4.3 原有无预置闭环回归

既有 `GuidelineServiceTest`、`GuidelineSecurityTest`、`GuidelineMvcTest` 均继续通过，原 `/medical/guidelines/qa` 与管理员导入/停用接口行为未变。

## 5. 本地性能基线

### 5.1 测量条件与局限

- **硬件与运行时**：`Windows 10 10.0`（12 逻辑核），`Java 11.0.2 (Oracle Corporation)`。
- **日志条件**：Logback root level = `WARN`（基线与改后一致；若开启 DEBUG，Spring MockMvc 每请求 DEBUG 日志会显著拉低吞吐并掩盖锁表现）。
- **数据隔离**：全部进程内数据（内存 `GuidelineService` + 本机 `127.0.0.1` 临时 HTTP stub），无数据库、无 Redis、无链、无真实外网调用。真实模型服务延迟未计入本基线（仅测到本机 loopback stub 的开销）。
- **基准程序（全部为仓库内已提交代码，不依赖临时脚本）**：
  - 主基准类：`HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelinePresetBenchmark.java`（`main` 手动运行，Surefire 默认 `*Test` 规则不会自动执行它）。
  - 日志配置：仓库内已提交 `HRIP_Backend_match/guideline-mvc-test/src/test/resources/logback.xml`（root level = `WARN`），直接放在 `target/test-classes` 即生效，无需外部临时配置文件。
  - 复现命令（在仓库根目录 PowerShell 执行）：
    ```powershell
    D:\tools\apache-maven-3.9.9\bin\mvn.cmd -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml clean test
    $report = Get-Content HRIP_Backend_match/guideline-mvc-test/target/surefire-reports/TEST-com.ruoyi.test.GuidelineMvcTest.xml -Raw
    $cp = ($report | Select-String -Pattern 'name="java.class.path" value="([^"]*)"').Matches[0].Groups[1].Value -replace '&amp;','&'
    java '-Duser.language=en' -cp $cp com.ruoyi.test.GuidelinePresetBenchmark
    ```
  - 本仓库内基准类在审查修复后（同一工作树）完整重跑一次，下文 5.2/5.3 表内数字**全部来自这一次仓库内基准程序输出**。

### 5.2 MockMvc 场景（每档 n=4000，预热 300，统一角色 `doctor`，root log level `WARN`）

| 场景 | 并发 | 吞吐 rps | 平均 ms | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 旧 `/qa` `demo=true`（命中子串演示，回归参考） | 1 | 5231.2 | 0.191 | 0.131 | 0.454 | 0.891 |
| 旧 `/qa` `demo=true`（回归参考） | 2 | 19997.5 | 0.096 | 0.070 | 0.216 | 0.352 |
| 旧 `/qa` `demo=true`（回归参考） | 4 | 32195.8 | 0.119 | 0.096 | 0.228 | 0.393 |
| 旧 `/qa` `demo=true`（回归参考） | 8 | 43682.7 | 0.154 | 0.110 | 0.262 | 0.995 |
| 旧 `/qa` `demo=false`（未配置模型拒绝，回归参考） | 1 | 15345.0 | 0.065 | 0.047 | 0.134 | 0.325 |
| 旧 `/qa` `demo=false`（未配置模型拒绝） | 2 | 27103.8 | 0.073 | 0.048 | 0.176 | 0.270 |
| 旧 `/qa` `demo=false`（未配置模型拒绝） | 4 | 43478.8 | 0.078 | 0.054 | 0.165 | 0.321 |
| 旧 `/qa` `demo=false`（未配置模型拒绝） | 8 | 64251.6 | 0.100 | 0.075 | 0.174 | 0.388 |
| **预置 `/qa/preset`（即时模型 seam，纯内存核验）** | 1 | **16027.0** | 0.062 | 0.047 | 0.118 | 0.234 |
| **预置 `/qa/preset`（即时模型 seam）** | 2 | **29306.6** | 0.067 | 0.051 | 0.140 | 0.218 |
| **预置 `/qa/preset`（即时模型 seam）** | 4 | **42326.8** | 0.087 | 0.071 | 0.170 | 0.262 |
| **预置 `/qa/preset`（即时模型 seam）** | 8 | **51397.3** | 0.131 | 0.094 | 0.199 | 0.345 |
| 预置 `/qa/preset`（`OUTBOUND_DISABLED` 直接拒绝，并发 4） | 4 | 53495.3 | 0.067 | 0.041 | 0.184 | 0.327 |

**改动前已记录的原始基线**：合并前安全准备提交 `f7860d2` 的 [`docs/guideline-a-outbound-contract-prep.md` §6](guideline-a-outbound-contract-prep.md#6-改动前同环境延迟与并发基线实测) 已在改动 A 代码**之前**（`3ec6f74`）记录旧 `/qa` 每档每线程预热 75 次（共 300 次）、测量 4000 次的基线：DEBUG 默认日志下 `demo=true` 并发 1/2/4/8 rps = 1926.6 / 5163.1 / 8979.9 / 11539.7（mean 0.518/0.384/0.440/0.683 ms），`demo=false` rps = 4790.3 / 5425.0 / 11240.7 / 10221.4。由于那次运行使用默认 DEBUG 日志且当时基准草稿未入库，而本次 `GuidelinePresetBenchmark` 统一在已入库 `logback.xml`（WARN）下测量（预热 300 次为全局预热），**两者的数值差异主要反映日志级别/预热口径差异，旧 `/qa` 业务代码本身未改动**；因此旧 `/qa` 在上表只作为同条件回归参考，不作性能提升或下降结论。预置接口数据代表 A 新增接口在本环境的实测开销基线。

### 5.3 本机回环 HTTP 模型调用与真实 socket 链路

预置 `/qa/preset` 经 `FactoryPresetModelClient` 调用本机 loopback HTTP stub（`HttpURLConnection` → JDK 内置 `com.sun.net.httpserver`）：

| 场景 | 并发 | 样本 n | 吞吐 rps | 平均 ms | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| MockMvc 内调预置 → 本机 loopback HTTP 模型 stub | 1 | 4000 | 64.4 | 15.524 | 15.507 | 16.377 | 16.919 |
| 同上 | 2 | 4000 | 129.1 | 15.483 | 15.475 | 16.331 | 16.890 |
| 同上 | 4 | 4000 | 257.8 | 15.506 | 15.504 | 16.340 | 16.703 |
| 同上 | 8 | 4000 | 619.4 | 12.409 | 15.037 | 16.389 | 17.105 |
| 真实 socket HTTP → API 桥（MockMvc）→ 本机 loopback HTTP 模型 stub | 1 | 600 | 32.2 | 31.029 | 31.018 | 32.270 | 32.681 |
| 真实 socket HTTP → API 桥 → 本机 loopback HTTP 模型 stub | 2 | 600 | 64.5 | 30.965 | 30.992 | 32.189 | 32.787 |
| 真实 socket HTTP → API 桥 → 本机 loopback HTTP 模型 stub | 4 | 600 | 129.0 | 30.898 | 30.965 | 32.410 | 33.772 |
| 真实 socket HTTP → API 桥 → 本机 loopback HTTP 模型 stub | 8 | 600 | 261.0 | 29.368 | 30.778 | 32.242 | 32.974 |

### 5.4 结论（仅限本机基线，不设部署阈值）

1. **无共享锁退化**：纯内存核验（即时模型 seam）吞吐随并发从 1 → 8 扩展约 3.21 倍（16,027 → 51,397 rps），p95 保持约 0.12–0.20 ms，没有因旧 `/qa` 的 `synchronized` 方法锁而串行化。
2. **本机回环 HTTP 固定开销主导单次延迟**：在本机 JDK 11.0.2 + `HttpURLConnection` 直连 loopback 场景下，单次 TCP 模型跳固定耗时约 15.5 ms（与并发数无关的常数项），API 与模型两跳串联时约 30.9 ms；吞吐随并发近似线性扩展（1→2→4→8 并发对应 rps 64.5 → 128.9 → 257.4 → 617.3），说明预置外发路径不阻塞其它并发请求。`HttpURLConnection` 每次 `disconnect()` 不复用长连接也是固定开销的一部分；若后续 B/C 需要更高模型并发吞吐或更低调用延迟，应单独评估连接池/异步客户端，不在本票 A 内扩展。
3. **阈值说明**：本机 12 核 Windows 桌面环境与生产部署（容器规格、CPU 限制、网络 RTT、真实 `ai.factory.pub` 延迟与限流）不同，因此**本文只记录本地基线数据，不设部署环境性能阈值**。
