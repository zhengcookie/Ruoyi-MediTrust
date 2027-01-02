# 指南原型隔离环境基线证据（Issue #145）

- 本轮核验日期：2027-01-02（Asia/Shanghai）
- 代码基线（#145 原始核验）：分支 `ticket/145-isolation-baseline`，核验起点 HEAD `b26a9d058ce7bc71c78cf49453b04b135e46d572`；下文 §1 原表保留该起点的历史实测数字。
- 合并后复跑基线（2027-01-02 补充）：集成分支 `feat/guideline-spec143-closeout`（合并收口 tip `93e4bac` 及代码评审修复提交），合并后实测结果见 §1 原表下方的「合并集成状态复跑结果」；原 T0 部分完成结论与各条测试身份/进程级限制声明保持不变。
- 工具链：Windows；`D:\tools\apache-maven-3.9.9\bin\mvn.cmd`（Apache Maven `3.9.9`）+ JDK `11.0.2`（`C:\Program Files\Java\jdk-11.0.2`）。
- 范围与硬边界：只核验仓库内指南原型的离线测试构造、配置自检边界与无既有库/链连接的证据。**未启动默认 Spring Boot 应用**，未连接、初始化、迁移、重置或修改任何既有数据库、Redis、区块链节点、证书或密钥，未调用真实外部模型。
- 依据：原始 T0～T10 条款逐字保存于 [`guideline-t0-t10-acceptance-baseline.md`](guideline-t0-t10-acceptance-baseline.md) 附录 A（#144 已找回并经维护者确认），当前逐项状态见其 T0 节。本文证明的是**#145 票级 3 条验收标准**，**不是原始 T0 整体通过，也不是生产环境隔离证明**。

## 1. 本轮可复现测试方法与实测结果

> 在 PowerShell 下 `-D` 参数须加单引号（否则 `-Dsurefire.failIfNoSpecifiedTests=false` 会被拆成非法生命周期阶段 `.failIfNoSpecifiedTests=false`）。以下命令均在 worktree 根目录或 `HRIP_Backend_match/` 下离线执行（`-o`），未下载依赖。

| 项目 | 实际命令与工作目录 | 2027-01-02 实测结果 | 覆盖范围与限制 |
| --- | --- | --- | --- |
| 独立 MockMvc 定向测试 | 工作目录 `<worktree>`：`& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml '-Dtest=GuidelineMvcTest' test` | 22:09:55+08:00 完成，耗时 22.616s，`Tests run: 3, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`，退出码 0（起点 HEAD `b26a9d0`） | 只执行 [`GuidelineMvcTest`](../HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineMvcTest.java#L60) 的 3 个方法（`authorizationAndEndToEndResponses`、`newVersionReplacesActiveEvidence`、`duplicateImportIsRejectedAndRestartClearsMemory`）。旧文档写的 `11a329d` 1/1 是更早 SHA 的历史结果，已被当前测试数取代 |
| 隔离基线新增单测 + 相关既有定向单测 | 工作目录 `<worktree>/HRIP_Backend_match`：`& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -pl ruoyi-system -am '-Dtest=GuidelineIsolationBaselineTest,GuidelineServiceTest,GuidelineSecurityTest,MediTrustStartupSelfCheckTest' '-Dsurefire.failIfNoSpecifiedTests=false' test` | 22:12:38+08:00 完成，Maven 总耗时 24.703s，合计 `Tests run: 24, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`，退出码 0。分项：[`GuidelineIsolationBaselineTest`](../HRIP_Backend_match/ruoyi-system/src/test/java/com/ruoyi/system/guideline/GuidelineIsolationBaselineTest.java) **4/4**、`GuidelineServiceTest` **8/8**、`GuidelineSecurityTest` **5/5**、`MediTrustStartupSelfCheckTest` **7/7** | 使用 JUnit 5 + Spring `AnnotationConfigApplicationContext` 轻量容器（非完整 Boot 应用）；不启动 Web 服务、不加载生产 Druid/Redis/链 Bean。按主代理纪律只跑定向单测，未跑全量测试 |

#### 合并集成状态复跑结果（2027-01-02，feat/guideline-spec143-closeout）

| 运行方与代码状态 | 实际命令与工作目录 | 实测结果 | 覆盖范围说明 |
| --- | --- | --- | --- |
| 评审修复执行者本机实测（`feat/guideline-spec143-closeout`，`93e4bac` + 评审修复代码，严格 `fragmentId` 非空校验 + 检索器重命名） | 工作目录 `<repo>/HRIP_Backend_match`，离线 `mvn -o -f guideline-mvc-test/pom.xml -Dtest=GuidelineMvcTest test`（Maven 可执行文件 `D:/tools/apache-maven-3.9.9/bin/mvn.cmd`） | `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`，退出码 0 | [`GuidelineMvcTest`](../HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineMvcTest.java#L60-L234) 当前全部 **6 个方法**（`authorizationAndEndToEndResponses`、`newVersionReplacesActiveEvidence`、`duplicateImportIsRejectedAndRestartClearsMemory`、`httpLifecycleTracesCitationsToOnlyEnabledVersion`、`restartClearsImportedVersionsAndConcurrentContextsDoNotShareState`、`qaRejectsBlankOrMissingQuestionWithBusinessErrorBody`），取代起点 `b26a9d0` 时的 3 个方法记录 |
| 评审修复执行者本机实测（同上评审修复代码，带真实本地 v2 语料参数，评测非跳过） | 工作目录 `<repo>/HRIP_Backend_match`，离线 `mvn -o -pl ruoyi-system -am -Dtest=Guideline*Test -Dsurefire.failIfNoSpecifiedTests=false` 并附 `-Dguideline.eval.corpus`（本机 TEMP 下 `guideline153-corpus-v2.txt`）、`-Dguideline.eval.questions`（`docs/guideline-source-evaluation-146.md`）、`-Dguideline.eval.truth`（`docs/guideline-153-evaluation-truth.tsv`）、`-Dguideline.eval.out`（系统 TEMP 下 `guideline153-reviewfix-results.tsv`） | 合计 `Tests run: 43, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`，退出码 0。分项：`GuidelineServiceTest` **19/19**（原 17 个测试方法断言全部原样保留并通过 + 新增 2 个严格 `fragmentId` 测试；6 处早期 2 参数 `Citation` 正向测试桩补齐真实 fragmentId）、`GuidelineIsolationBaselineTest` **4/4**、`GuidelineEvidenceLifecycleTest` 3/3、`GuidelinePresetConcurrencyTest` 3/3、`GuidelinePresetServiceTest` 6/6、`GuidelineSecurityTest` 5/5、`GuidelineStrictValidationTest` 2/2、`GuidelineRetrievalEvaluationTest` 1/1（`EVAL_SUMMARY`：hits=24/24、correctRefusals=6/6、traceableSuccess=24、safetyViolations=0） | 与上一行合计本执行者定向复跑 49 项全过；评测输出 TSV 写入系统临时目录，仓库内结果 TSV 与 truth TSV 均无改动 |
| 主代理（lead）在合并收口 tip `93e4bac` 上的全量/前端测量（主代理报告值，非本评审修复子任务重跑全量） | 主代理在 `93e4bac` 串行执行的离线全量后端 Reactor、全模块 guideline 测试与前端检查 | ① `ruoyi-system` 全量 `Guideline*Test` **41/41**（评审修复新增 2 个测试前；评审修复后由本执行者实测为 **43/43**）；② `GuidelineMvcTest` **6/6**；③ `guideline-mvc-test` 全模块 `mvn test` **27/27**；④ 全后端离线 Reactor：**449 run / 0 failures / 0 errors / 11 skipped，BUILD SUCCESS**；⑤ 前端 `npm run test`：**Test Files 11 passed (11)，Tests 74 passed (74)**；`npm run type-check` 退出码 **0**；`npm run lint:check` 退出码 **0** | 全量与前端数字明确归属主代理在 `93e4bac` 的测量；本执行者按纪律只运行了上两行定向命令，未重跑全量 Reactor / 全量前端套件 |

### 独立测试模块为什么必须显式 `-Dtest=GuidelineMvcTest`

- [`guideline-mvc-test/pom.xml`](../HRIP_Backend_match/guideline-mvc-test/pom.xml#L5-L15) 声明 `ruoyi-common`、Spring MVC/Test `5.3.21`、JUnit `5.7.2`；build-helper 把 admin/system/framework 主源码加入 test source，compiler `testIncludes` 只筛生产源码编译范围（`GuidelineController`、`guideline/*`、`GlobalExceptionHandler`）与 `com/ruoyi/test/*` 测试；Surefire `3.2.5` **未在 POM 内固定测试类白名单**。
- 当前 `src/test/java/com/ruoyi/test/` 下除 `GuidelineMvcTest` 外还有 `GuidelinePresetMvcTest`、`GuidelinePresetHttpE2ETest`（真实 loopback socket）、`GuidelineRevocationMvcTest`、`GuidelinePresetAuditFilterTest`、`GuidelinePresetResilienceMvcTest` 等。因此不带 `-Dtest` 的模块 `test` **不等于**只跑内存 MockMvc 测试，也可能出现本机回环 socket I/O；本轮命令固定 `-Dtest=GuidelineMvcTest`。

### 新增 `GuidelineIsolationBaselineTest` 的测试先行（TDD）记录

- **RED**：首轮先写断言并做反向对照（把测试 2 的「容器中无 `DataSource`」故意反写成「非空」，另测试 3 有一行误取未注册的自检 Bean），运行 `GuidelineIsolationBaselineTest` 得 `Tests run: 4, Failures: 1, Errors: 1`：1 个 `AssertionFailedError`（反向对照如期失败，证明断言非恒真）+ 1 个测试代码自身的 `NoSuchBeanDefinitionException`。
- **GREEN**：修正测试 3 笔误、恢复「`DataSource` 数量为 0」断言并移除多余空容器代码后，上述 4 个测试连同 3 个既有定向测试类共 24 项全部通过（见上表）。该 RED 是测试断言自检对照，不是应用缺陷。

## 2. 「无既有数据库和链连接」证据与未覆盖边界

### 2.1 源码与配置静态证据（可复跑）

在仓库执行（只读检查，输出为本轮结果摘要）：

```powershell
# 命令（rg/grep 均可，本轮用 grep 工具等价正则）：
# pattern: DataSource|JdbcTemplate|SqlSession|Mapper|Redis|RedisTemplate|StringRedisTemplate|FISCO|Web3j|BcosSDK|HttpClient|HttpURLConnection|RestTemplate|java\.net\.Socket|java\.io\.File|Files\.|Path\.of|Paths\.get
# path: HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline
```

19 处匹配全部落在以下三类，**没有任何类 import 或使用链 SDK/链写入接口、JDBC/DataSource/Redis 客户端或文件持久化到指南业务逻辑**：

1. `GuidelineService.java`：**0 处匹配**。文档存于进程内 `LinkedHashMap`（合并后行号：[`GuidelineService.java:83`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L83) `documents` 与 `:84` `documentRevisions`），导入、版本替换、停用和问答均只改内存。
2. `GuidelineSecurity.java`：仅命中 `SysUserMapper` / `SysRoleMapper`（第 6–7、33–34、65–70 行）。生产 `@Autowired` 构造器每次实时查数据库（注释明确不使用 Redis 缓存角色快照）；本轮隔离测试不调用该生产构造器，改用公共 `RoleVerifier` 构造器（[`:37`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineSecurity.java#L37)）注入纯内存 lambda。
3. `FactoryPresetModelClient.java`（`:115,121-122`）与 `FactoryFictionalDemo.java`（`:73,96`）：仅命中 `HttpURLConnection`（模型 HTTP 调用，不是数据库/链客户端）。本轮测试**未实例化或调用**真实外部模型 HTTP 客户端（问答测试直接调用 `GuidelineService.ask`，未配置模型时走合并后 `:279` `model == null` 分支返回 `MODEL_UNAVAILABLE`（启用快照过滤见 `:254` `if (d.enabled)`））。

配置侧对照（说明为什么不启动默认 Boot 应用）：[`application.yml:55`](../HRIP_Backend_match/ruoyi-admin/src/main/resources/application.yml#L55) 默认 `spring.profiles.active=druid`、`:202` 默认 `fisco.nodeList` 为 `127.0.0.1:20200`；[`application-druid.yml:10-13`](../HRIP_Backend_match/ruoyi-admin/src/main/resources/application-druid.yml#L10-L13) 默认数据库指向 `jdbc:mysql://localhost:3306/meditrust`（用户 `root`）。启动默认生产应用会尝试连接本地 MySQL/Redis/链配置，因此本轮全程不启动它。

### 2.2 不可达占位端点下的动态实证（Spring 属性绑定）

[`GuidelineIsolationBaselineTest.java`](../HRIP_Backend_match/ruoyi-system/src/test/java/com/ruoyi/system/guideline/GuidelineIsolationBaselineTest.java) 使用纯虚构属性与不可达占位地址，经 `MapPropertySource` + Spring `@Value` 真实注入 [`MediTrustStartupSelfCheck`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/config/MediTrustStartupSelfCheck.java#L32-L79)：

| 测试方法 | 关键输入（全为虚构） | 断言与结论 |
| --- | --- | --- |
| `startupSelfCheckBindsPropertiesAndFailsClosedWithoutLeakingPassword` | 只给 `spring.datasource.druid.master.password`（虚构哨兵串 `SentinelDbPass_145_DoNotLeak`，非任何真实凭据）与 `local-demo`，其余必需项留空 | `context.refresh()` 触发 `@PostConstruct check()` 抛 `BeanCreationException`；因果链消息含 `MediTrust 启动自检失败` 及缺失键名（`spring.datasource.druid.master.url`、`fisco.nodeList` 等），且**所有层 message 均不含哨兵密码值** |
| `startupSelfCheckPassesWithUnreachablePlaceholderEndpointsWithoutConnecting` | DB URL `jdbc:mysql://127.0.0.1:1/isolation_145_unreachable?connectTimeout=1000&socketTimeout=1000`、`fisco.nodeList=127.0.0.1:1`、不存在的证书目录相对路径 `target/nonexistent-isolated-cert-dir-145`、虚构密钥串 | 自检 Bean 正常创建并通过 `check()`；容器 `getBeansOfType(DataSource.class)` 数量为 **0**。证明自检**只做字符串 `isBlank` 存在性检查**（`:106-110`），不会连 DB/链或检查证书目录存在，也不会创建 `DataSource` |
| `guidelinePrototypeRunsInMemoryWithUnreachablePlaceholdersAndNoDatabase` | 上述占位 DB/链属性 + `spring.redis.host=127.0.0.1`、`spring.redis.port=1`、置空 `FACTORY_API_KEY`/`FACTORY_PRESET_API_KEY`、显式 `meditrust.demo.local-enabled=false`，仅注册 `GuidelineService` 与内存 `RoleVerifier` 的 `GuidelineSecurity` | 容器无 `DataSource`；匿名与 `patient` 角色无权限、`doctor` 角色有权限；导入虚构文本后 `ask(q,false)` 返回 `MODEL_UNAVAILABLE`（`demo=false`、引用为空），`ask(q,true)` 返回演示替身 `SUCCESS`（`demo=true`、`exactText` 与 `paragraph-1` 精确引用）；停用后返回 `NO_EVIDENCE`；新建独立 `GuidelineService` 实例 `list()` 为空（进程内易失、无持久化恢复） |
| `roleVerifierFailureDeniesAccessInsteadOfThrowingDatabaseError` | `RoleVerifier` 模拟角色查询失败抛 `IllegalStateException("simulated unreachable jdbc:mysql://127.0.0.1:1")`（仅构造异常文本，不发连接） | `GuidelineSecurity.hasRole` 捕获 `RuntimeException` 后 fail-closed 返回 `false`（`doctor` 与 `admin` 均为 false），对应生产代码 `:49-53` 的降级拒止分支 |

**重要双向边界（防止误读）**：不可达 `127.0.0.1:1` 端口和不存在的证书目录下自检仍然打印「MediTrust 启动自检通过」（实测日志含 `localDemoMode=true, exposeVerificationCode=false`），这恰好证明：

- 自检日志本身**不能证明连上了真实或隔离的 DB/链**，也**不能单独满足原始 T0 的「启动日志或配置检查能表明当前使用的是预期环境」**。
- 反过来，上述测试能证明「这些被测代码路径不需要可连通的 DB/Redis/链/证书即可运行」，而不是证明「操作系统禁止本进程联网」——JVM 进程本身没有做 OS 级网络沙箱。若未来代码在包外新增硬编码连接逻辑，本测试的属性占位约束不到，需要重新做静态审查与网络层隔离。

### 2.3 前端隔离脚本、既有旁证与未覆盖项

- **隔离浏览器脚本（非本轮重跑）**：[`GUIDELINE-ISOLATED.md`](../ruoyi-web-vue3-ts/e2e/GUIDELINE-ISOLATED.md#L3-L25) 说明 bridge 与 Vite 绑定 `127.0.0.1:51971` / `51972`，浏览器只放行 `http://127.0.0.1:51972`，禁用 service worker 与 Chromium 背景联网并检查 WebSocket，Vite 唯一测试代理指向 `51971`。该文档明确写明：「测试用 MockMvc 安全上下文不等于生产登录、网络边界或数据库集成测试」「这些是测试进程层约束，不是操作系统防火墙或对第三方进程的网络隔离保证」。`#144` 在 2027-01-01 曾记录该脚本 5 条 PASS（见基线 §3），本轮**未重跑浏览器 E2E**，不把该历史结果写成今日新结果。
- **CI 旁证（非本轮离线证据）**：旧文档引用的 CI run `53262846114`（head `51f26f5`、JDK `11.0.33`、常规 `mvn -B test` 通过）是另一提交、另一环境下的普通 reactor CI 记录，未固定 Maven 3.9.9、未运行 `guideline-mvc-test/pom.xml`，且 CI 可访问外网依赖源，故不作为离线或出口隔离证明。
- **本机工具探测（本轮沿用先前已核实值）**：PATH 中无 `mvn`/`mvnw`，故所有命令显式使用 `D:\tools\apache-maven-3.9.9\bin\mvn.cmd`；先前探测当前会话连不上 Docker Desktop Linux named pipe，本轮未使用、未启动任何容器或新装依赖。
- **未覆盖边界汇总**：
  1. 未建立独立持久化配置目录、文件目录或检索索引目录（原型纯内存，无文件/索引导入）；
  2. 未验证生产 Spring Boot 完整启动（含 Druid 连接池、Redis、JWT 过滤器链、完整 Mapper/SQL、链 SDK 初始化）在隔离部署下的行为；
  3. 未连接既有 `meditrust` 库，按 #143 约束不核验原清单第五节提到的既有库表差异（如合约登记表缺失、原「18 条存证」现状）与 WSL/Windows 链证书差异；
  4. 未做 OS 防火墙、容器网络命名空间或外部出口抓包级阻断证明；
  5. 未做全量后端测试（按纪律交由主代理最后串行执行），「原有业务不受影响」仅在已运行的定向测试范围内有证据；
  6. 未读取未跟踪文件 `factory-model-config.example.ps1` 的内容，也未将其纳入证据或提交；未核验机器上是否存在其他未跟踪凭据文件。

## 3. 测试身份与进程级限制为什么不等于真实认证或生产隔离（AC2）

1. **测试身份可伪造、绕过真实登录链**：本轮单测与 `GuidelineMvcTest` 中的 `LoginUser` 都是测试代码用 `new UsernamePasswordAuthenticationToken(...)` 直接塞进 `SecurityContextHolder`（如合并后 `GuidelineMvcTest.java:243` `role(String key)` 及本测试 `GuidelineIsolationBaselineTest.java:186` `authenticateWithRole`），角色列表由测试内存对象提供。`GuidelineSecurity` 测试用 `RoleVerifier` 只是读这些内存角色（`GuidelineSecurity.hasEnabledRole`），完全绕过了生产 JWT 过滤器、登录接口、密码校验、Redis 会话/令牌与数据库 `sys_user`/`sys_role` 实时查询。
2. **403 映射是测试上下文行为**：`GuidelineMvcTest` 与 `GUIDELINE-ISOLATED.md` 中的权限测试依赖自定义测试 `@RestControllerAdvice` / MockMvc 方法安全上下文返回 403（见基线 §3 边界提醒）；这验证了 `GuidelineController` 的 `@PreAuthorize("@guidelineSecurity.hasRole('admin')")` / `'doctor'`（[`GuidelineController.java:39-71`](../HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/GuidelineController.java#L39-L71)）注解与 `GuidelineSecurity` 判定逻辑本身，不等于验证了生产鉴权过滤器链、会话撤销、CSRF/CORS 或真实账号生命周期。
3. **进程级网络限制不等于生产隔离**：`127.0.0.1:51971/51972` 绑定与 Playwright 路由拦截只约束该测试脚本拉起的浏览器和 bridge；测试 JVM 进程本身不受 OS 防火墙或网络命名空间强制隔离约束，同机其他进程不受限制。同理，`RoleVerifier` 异常返回 false 只证明角色核验异常时的 fail-closed 行为，不证明外部攻击者无法伪造测试桥身份。真实认证、撤权链与出口隔离归属后续 #152（需另行明确授权环境）。

## 4. 原始 T0 标准逐项核对（仍为「部分完成」，完整验收未通过）

> 以下逐字摘自 [`guideline-t0-t10-acceptance-baseline.md`](guideline-t0-t10-acceptance-baseline.md) 附录 A `## T0｜固定范围，准备隔离的开发环境`（该文件由 #144 逐字恢复维护，本票只读未改）。

**原始「做什么」**：

1. 明确首期只处理**允许用于演示的规范文档**，不导入真实患者数据。
2. 为新功能准备独立的配置、文件目录和检索索引目录。
3. 开发和自动化测试优先使用独立测试数据库或测试替身，**不对当前已有 18 条存证记录的数据库直接执行迁移、初始化或重置**。
4. 规范问答阶段不调用真实链写入接口。
5. 明确模型服务使用的环境变量，密钥只在后端使用，不提交仓库。

**原始「验收」**：

- 启动日志或配置检查能表明当前使用的是预期环境，但不输出密码。
- 测试不修改现有病历、存证记录或链数据。
- 未配置模型密钥时，AI 功能提示未配置，原有业务不受影响。

| 原始 T0 要求 | 本轮核对结论 | 已覆盖证据 | 缺口（为什么不能勾完整 T0） |
| --- | --- | --- | --- |
| 验收 1：启动日志或配置检查表明预期环境，但不输出密码 | **部分满足** | 自检经 Spring 属性绑定测试证明缺项 fail-closed 且异常消息不含密码值；成功日志只打 `localDemoMode` 与 `exposeVerificationCode` 布尔值（`MediTrustStartupSelfCheck.java:102-103`） | 自检只查非空，在不可达占位 `127.0.0.1:1` 与不存在的证书目录下也会「通过」；没有专属「当前为隔离演示环境」标识/横幅；本轮未启动生产上下文产生真实启动日志 |
| 验收 2：测试不修改现有病历、存证记录或链数据 | **在本轮隔离测试路径内满足，整体环境未核验** | 本轮全部测试不启动生产数据源/链客户端，无 `DataSource` Bean、纯内存存储；未执行任何 DB/链写操作或迁移脚本 | 未连接既有库核对既有存证记录或表结构差异；未做生产上下文集成验证 |
| 验收 3：未配置模型密钥时 AI 功能提示未配置，原有业务不受影响 | **部分满足** | `GuidelineService` 无模型且 `demo=false` 时返回 `MODEL_UNAVAILABLE` 且无引用（合并后 [`GuidelineService.java:279`](../HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L279)，启用过滤 `:254`；合并后 `GuidelineServiceTest` 19/19 与 `GuidelineMvcTest` 6/6 实测全过，起点时 24 项定向测试亦全过） | 本隔离测试记录自身未执行全量套件；主代理随后在合并 tip `93e4bac` 测得全后端离线 Reactor 449 run / 0 failures / 0 errors / 11 skipped（归属主代理测量，见 §1 补充表）；生产普通问答 API 的模型接线与预置演示边界见基线 T2（`GuidelineController` 普通 `ask` 无独立模型配置时返回不可用，而非真实模型回答） |
| 做什么 2：独立配置、文件和检索索引目录 | **未满足** | 仅复用仓库现有 `application*.yml` 配置 | 指南原型无文件目录、无检索索引目录（纯内存字符串列表） |
| 做什么 1 / 3 / 4 / 5 | **部分满足 / 环境未核验** | 测试全部用虚构文本（非真实患者数据）、测试替身，未执行任何 DB 迁移/初始化/重置，未调用链写入接口；模型密钥仅从后端环境变量读取、未提交仓库（未跟踪样例 `factory-model-config.example.ps1` 未读取、未提交） | 首期对外演示资料的真实授权与规范来源仍未确认（见基线 T1 / #146）；原清单所述既有环境（原 18 条存证库、链证书差异）按 #143 硬约束未连接核验 |

**原始 T0 总体结论：仍为「部分完成」，完整验收未通过（与基线文档 §4、§5 状态一致，本轮不修改基线文档状态）。**

## 5. 核验结论与验收状态（#145 票级）

1. #145 要求的「隔离环境基线核验」已完成：在起点 `b26a9d0` 记录并复现了离线定向 MockMvc 3/3 与 `ruoyi-system` 定向 24/24 测试，并在合并集成分支上补跑更新了 `GuidelineMvcTest` 6/6 与 `Guideline*Test` 43/43（含评测 24/24、6/6，另附主代理 `93e4bac` 全量测量，见 §1），提供了源码静态依赖检查 + 不可达占位 DB/Redis/链端口下 Spring 属性绑定与内存运行实证，并列明未覆盖边界。
2. 测试身份（内存 `LoginUser` + `RoleVerifier`）与进程/脚本级网络约束（MockMvc、`127.0.0.1:51971/51972`、Playwright 路由拦截）均**不等于**真实认证或生产隔离。
3. **#145 票级验收通过 ≠ 原始 T0 整体通过**：原始 T0 仍为部分完成、完整验收未通过，缺口已在第 4 节逐项列明，本票不宣称完整 T0 验收。

### 验收状态

- [x] 记录隔离环境、测试方法、无既有数据库和链连接的证据与未覆盖边界。
- [x] 不把测试身份或进程级限制当成真实认证或生产隔离。
- [x] 对应原始 T0 标准未核对前不宣称完整验收。

说明：第 3 条指原始 T0 在核对尚未达到完整验收前，必须如实披露、不得宣称完整验收（原始 T0 条款本身已由 #144 逐字找回核对，但实现状态仍为部分完成）。

### 原始 T0 完整验收状态（单列跟踪，不属于上方 #145 票级勾选清单）

- [ ] 原始 T0 完整验收：未通过（部分完成），缺口见第 4 节；真实认证/出口隔离归 #152，独立持久化目录等待后续阶段实现。
