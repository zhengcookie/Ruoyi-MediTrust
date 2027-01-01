# T0～T10 原始验收基线与逐项核对（Issue #144）

- 核对日期：2027-01-01（北京时间）
- 核对基线：分支 `feat/fictional-guideline-qa-prototype`，核对时 HEAD / [PR #142](https://github.com/zhengcookie/Ruoyi-MediTrust/pull/142) 头提交 `e82b088a766f6ef048289b32ccff76003e7d404e`（本文件提交后会有新 docs 提交；代码证据行号基于上述头提交）
- 所属规格：[Issue #143](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/143)；实施票：[Issue #144](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/144)
- 权威原始清单：**附录 A 全文逐字保存**，UTF-8（LF）长度 **8740 字符**（末尾字符为 `？`，原文末尾本身不含换行），SHA-256 **`8fb295a821aa5286b2e409fb9e36445a16e80e8b4677d75dfee5da73cc527e42`**。按行提取下方 ````markdown` 围栏（从 ````markdown` 下一行 `# 云链医问` 起，到结束围栏 ```` 上一行 `…这个顺序你是否认可？` 止，行间以单个 `\n` 连接，不含结束围栏前的分隔换行）即可逐字节复原原始清单并校验该哈希。

## 1. 原始清单出处与维护者确认证据（为什么算“找回”，不是猜测或代拟）

1. **目标前提先由维护者确认**（本机 DSH 会话日志 `C:\Users\ZHENG\.dsh\sessions\--D-RUOYI_medical_trust-Ruoyi-MediTrust--\session-d14f3226-90ce-4b23-bc26-2de5423e5fe8\session.v4.jsonl.zstd`）：
   - `seq=112`（2027-01-01 16:20:59+08:00），维护者确认「1、建议：先以模拟数据的比赛原型为目标 2 现场大概率是ppt演示，最好有一个演示环境 3 建议：先做规范，再接模拟病历，降低排错和隐私风险。」
   - `seq=120`（16:24），维护者确认周期「一两个月」、先按本机资源评估。
   - `seq=695`（16:38:56），维护者要求「先给出现有仓库对应的具体开发任务清单」。
2. **清单首次完整产出**：同一会话助手消息 `seq=762`（2027-01-01T16:42:08.261+08:00），首行 `# 云链医问：基于现有仓库的开发任务清单`，正文 8740 字符（LF），SHA-256 即上方哈希。消息末尾询问：「这份任务清单是否符合你想做的系统？特别是：第一阶段先只做规范问答、第二阶段再接模拟病历和区块链，这个顺序你是否认可？」
3. **维护者明确确认清单与顺序**：同一会话 `seq=769`（2027-01-01T16:50:35.249+08:00），维护者原话：
   > `/poteto-help 可以，我想在另一个会话做个，怎么做呢`
4. **“找回”根因与逐字交叉验证**：
   - 助手随后在 `seq=781` 提醒过「此前的详细清单只在这次对话里，还没有保存成项目文件」，这是清单后来只剩交接摘要、详细条款未落库的直接原因。
   - 实施会话 `session-2d2446fb-650c-410b-aa88-6d8278586832`（同目录下 `session.v4.jsonl.zstd`）的 `user/message seq=9`（2027-01-01T16:57:32.953+08:00）开头粘贴了这份清单全文；仅将 CRLF 归一化为 LF 后，与 `seq=762` **逐字符完全相等**（8740 字符，SHA-256 相同）。该会话 `seq=36` 又发送了 612 字的 `/poteto-mode` 第一阶段实施提示词。
   - 后续用户消息未修改 T0～T10 验收条款；仅指示把 `factory.pub`（模型 `gpt-5.6-luna`）接入放到后续会话、在会话 `2d2446fb` 中更新清单摘要并整理 PR 且不合并（`seq=1198`），因此生成了只有摘要的 [`docs/guideline-prototype-handoff.md`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/guideline-prototype-handoff.md)。
5. **结论**：T0～T10 的原始验收标准**已找回且已由维护者明确确认**，并首次逐字持久化到仓库附录 A。不再属于 #143 所说的“缺失标准的阶段”。

## 2. 核对原则与不可越界约束

- 本票（#144）只交付“找回原始标准 + 逐项核对标准/状态/证据/未决项”，**不实施 T0～T10 或 A/B/C 的功能代码，也不因原始标准找回就宣称任何 T 阶段完整验收通过**。
- **PR #142 合并是后续 A→B→C 的前置门**：22:14 核对时 PR #142 为 `OPEN`、`MERGEABLE`、未合并（CI 检查 `后端单测`、`前端门禁` 均为 `SUCCESS`）；**后续 22:31:35 维护者已将 PR #142 合并入 `main`**（merge commit `08aef459379a3731ed9ca7cccbde53c6fa14e19a`）。[`docs/guideline-model-integration-plan.md`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/guideline-model-integration-plan.md) 规定严格顺序 `PR #142 → A → B → C`（对应 #147 → #151 → #152）。
- **外发与隐私边界**：当前仅允许向外部模型发送服务端预置的虚构案例（现阶段仅独立 CLI `FactoryFictionalDemo` 的固定蓝星花文本）；禁止患者、真实个人、机密或调用方自由文本外发。真实规范在取得明确授权并记录来源、许可范围、版本前，不得导入、评测或作为对外演示素材。
- **现有环境硬保护**：未经维护者另行明确授权，不连接、不初始化、不迁移、不重置、不修改现有 `meditrust` 数据库（含既有存证记录），不操作区块链节点、证书或密钥。原清单第五节表格中“项目库可只读连接”只是当时的现状描述，**不是当前可连接数据库的授权**。原清单写于 16:42 时的环境状态（42 张表、18 条存证、WSL 与 Windows 证书不一致）本次未去连接核实。
- **身份与临床边界**：MockMvc/浏览器测试桥注入的 `LoginUser` 或请求头身份不等于生产认证授权链；引用字符串匹配、单次真实模型成功调用和软件测试通过均不证明医学正确性或临床有效性；医学有效性、医生侧验收标准及合适审核人尚未确定（#143 Testing Decisions）。
- **性能阈值不编造**：A/B/C 计划与 #143 均规定性能阈值由部署目标确定、未确定前不作为通过。原 T1 也明确先不设“准确率 95%”之类数字，待题集实测后再定目标。

## 3. 本次实测验证证据（全部为安全离线/隔离测试，未触 DB、Redis、链、证书）

运行环境：Windows，Java 11，Maven 3.9.9（离线 `-o`），Node v24（Vitest 5.1.2），Playwright 自带 Chromium headless shell（`chromium_headless_shell-1255`）。

| 验证项 | 实际执行命令（目录） | 2027-01-01 实测结果 |
| --- | --- | --- |
| 后端定向单测（含 Factory 回环离线测试） | `D:\tools\apache-maven-3.9.9\bin\mvn.cmd -o -pl ruoyi-system -am '-Dtest=GuidelineServiceTest,GuidelineSecurityTest,FactoryFictionalDemoJUnitTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`（`HRIP_Backend_match/`） | 22:14:48 **BUILD SUCCESS**，`Tests run: 8, Failures: 0, Errors: 0, Skipped: 0`（`GuidelineServiceTest` 6、`GuidelineSecurityTest` 1、`FactoryFictionalDemoJUnitTest` 1） |
| 独立 MockMvc 接口/方法权限测试 | `& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test`（仓库根目录） | 22:15:15 **BUILD SUCCESS**，`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| Factory 独立离线脚本 | `& .\HRIP_Backend_match\ruoyi-system\src\test\factory-fictional-offline.ps1`（仓库根目录） | 输出 `Offline fictional model tests passed.`，退出码 0（仅回环 HTTP 服务，无外网模型调用） |
| 前端组件与导航测试 | `npm test -- src/view/guideline.test.ts src/components/__tests__/medical-ui.spec.ts`（`ruoyi-web-vue3-ts/`） | 2 个文件 **18 项全部通过**（`guideline.test.ts` 11 项、`medical-ui.spec.ts` 7 项） |
| 前端类型与 lint 门禁 | `npm run type-check`、`npm run lint:check`（`ruoyi-web-vue3-ts/`） | `type-check` 通过；`lint:check` **0 errors**（933 条既有风格 warning，不阻断） |
| 隔离浏览器端到端 | `$env:HARNESS_CHROMIUM="$env:LOCALAPPDATA\ms-playwright\chromium_headless_shell-1255\chrome-headless-shell-win64\chrome-headless-shell.exe"; node ruoyi-web-vue3-ts/e2e/guideline-isolated.cjs`（仓库根目录） | **5 条 PASS**：管理员导入 200；未配模型返回不可用且无引用；医生演示回答与精确原文引用；无依据拒答无引用；患者请求 403 且无未预期浏览器请求 |
| PR #142 远端状态 | `gh pr view 142 --json ...` | `OPEN`、`MERGEABLE`、头提交 `e82b088`，`后端单测` / `前端门禁` 均 `SUCCESS` |

边界提醒：独立 MockMvc 与浏览器桥通过自定义 `@ExceptionHandler(AccessDeniedException)` 把拒绝映射为 HTTP 403，并在测试上下文启用 `@EnableGlobalMethodSecurity`，**没有启动生产 JWT 过滤器链、真实登录、Redis 会话或完整后端**。`FactoryFictionalDemo` 历史上 2027-01-01 有过一次真实外部调用返回 `SUCCESS`（见 [`docs/fictional-guideline-prototype.md`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/fictional-guideline-prototype.md)），本次核对未重跑外部调用、未读取任何密钥。

## 4. T0～T10 状态总览

“部分完成”指现有原型具备可验证的局部能力，但对照附录 A 的验收条款**不能勾选为完整验收**。

| 阶段 | 优先级（原文） | 对照原始验收的保守状态 | 所属规格 #143 后续跟踪票 |
| --- | --- | --- | --- |
| T0 隔离环境与范围 | P0 | 部分完成 | #145（另涉 #152 隔离认证/出口） |
| T1 规范资料与测试问题 | P0 | 未完成（仅虚构占位文本） | #146 |
| T2 接口契约与模型适配 | P0 | 部分完成（普通 API 未接真实模型） | #147（A）、#151（B） |
| T3 文档导入、版本与切分 | P0 | 部分完成（仅内存文本、无版本语义） | #148 |
| T4 规范检索能力 | P0 | 部分完成（仅字面连续子串基线） | #153 |
| T5 生成、引用校验与拒答 | P0 | 部分完成（字符串级引用校验） | #147（A）、#151（B） |
| T6 医生端问答页面 | P0 | 部分完成（组件与隔离桥验证） | #153（另涉 #152 真实认证） |
| T7 管理端、权限与审计 | P1（接口权限 P0） | 部分完成（权限判断有测试，审计未实现） | #152（另涉 #148） |
| T8 测试、评测与演示 | P0 | 部分完成（测试通过，题集/指标/备份视频缺） | #146、#153、#152 |
| T9 授权模拟病历问答 | P2（依赖 T3～T8 稳定） | 未完成（未开始，符合第二阶段定位） | #149 |
| T10 病历引用存证与验真 | P2（依赖 T9 与链环境核验） | 未完成（未开始，链/证书差异未核验） | #150 |

## 5. 逐项标准、证据与未决项明细

> 每阶段的“原始标准”以**附录 A 对应章节逐字全文**为准；以下列出关键验收条款原文锚点与当前仓库证据、未决项。

### T0｜固定范围，准备隔离的开发环境（P0）——部分完成

- **原始验收锚点**（附录 A T0）：
  - 启动日志或配置检查能表明当前使用的是预期环境，但不输出密码。
  - 测试不修改现有病历、存证记录或链数据。
  - 未配置模型密钥时，AI 功能提示未配置，原有业务不受影响。
- **已满足与证据**：
  - 测试全部使用内存 `GuidelineService` 或独立 POM 测试上下文，不启动默认 Spring Boot 数据源/Redis/链，本次所有测试在不连接 DB/链的情况下通过；`git diff 024fc88..e82b088 --name-status` 未改动 `sql/`、`application-druid.yml`、Mapper 或链网关，文档与文件均不落在公开 `/profile/**` 下。
  - 密钥仅由后端环境变量读取：[`FactoryFictionalDemo.java:32-33`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/FactoryFictionalDemo.java#L32-L33) 读 `FACTORY_FICTIONAL_DEMO_ENABLED` 与 `FACTORY_API_KEY`，`:41-44` 校验字符格式，不读 `NEW_API_KEY`、不打印密钥；仓库未提交任何密钥文件（未跟踪的 `factory-model-config.example.ps1` 不纳入提交）。
  - 未配置密钥时 `FactoryFictionalDemo` 默认关闭或返回 `Fictional model demo unavailable.` 且退出码非零（[`FactoryFictionalDemo.java:36-44`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/FactoryFictionalDemo.java#L36-L44)）；普通问答 `demo=false` 且无模型时返回 `MODEL_UNAVAILABLE`（[`GuidelineService.java:103`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L103)），测试替身只在显式 `demo=true` 时启用并明确标注 `demo=true`（`:80-86`）。
- **未决项 / 缺口**：
  - 未建立独立持久化配置目录、文件目录或检索索引目录（当前完全没有文件/索引导入，纯进程内存）。
  - 没有显式的“当前环境为隔离演示环境”启动横幅或配置自检日志；本票未启动生产配置检查日志。
  - 浏览器桥身份由可伪造请求头提供，网络约束在测试进程/脚本层而非 OS 防火墙隔离（`ruoyi-web-vue3-ts/e2e/GUIDELINE-ISOLATED.md`）。
  - 原清单第五节环境差异（库缺合约登记表、WSL 与 Windows 链证书不一致）未核验，按 #143 约束保持不触碰。
  - 跟踪归属：#145（隔离基线）、#152（真实认证与出口隔离）。

### T1｜准备首批规范资料和测试问题（P0）——未完成

- **原始验收锚点**（附录 A T1）：
  - 每个问题都有预期的依据或预期拒答结果。
  - 演示资料不包含真实患者隐私。
  - 能说明资料出处和使用权限；无法确认授权的资料不作为对外演示素材。
  - 另见“做什么”：支持 TXT/DOCX/文本型 PDF；元数据含生效状态；覆盖有答案、无答案、正确段落、两资料冲突或版本不同四类问题；明确不设未实测的准确率数字。
- **已满足与证据**：
  - 现有内容均为代码/测试中的虚构文本（`蓝星花`、`Blue flower is made of paper.`、`蓝星综合征`），[`docs/fictional-guideline-prototype.md:3`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/fictional-guideline-prototype.md#L3) 明确声明非真实规范，不含患者隐私。
  - `GuidelineServiceTest` 覆盖了有答案、无答案、定位到正确段落（`paragraph-2` 而非标题）等局部断言。
- **未决项 / 缺口**：
  - **真实授权规范 0 份**：来源许可、比赛展示及模型外发授权均未确认（#143 明确未授权真实规范不得导入/使用/评测）。
  - **不支持文件导入**：`GuidelineController.java:14,19-21` 仅接收 JSON 字符串字段，无 TXT 文件读取、DOCX 或文本型 PDF 解析器，也没有扫描件边界提示。
  - 无结构化题集文件（带问题、预期依据/预期拒答、参考答案、片段定位）；无“两份资料冲突或版本不同”的预期结果测试。
  - 元数据无独立“生效状态/生效日期”字段（只有 `enabled` 布尔值，[`GuidelineService.java:18-30`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L18-L30)）。
  - 跟踪归属：#146。

### T2｜确定接口契约和模型适配边界（P0）——部分完成

- **原始验收锚点**（附录 A T2）：
  - 前后端对同一份接口约定能够处理成功、拒答、超时和未授权。
  - 模型 API 的密钥不会进入浏览器或前端代码。
  - 假模型结果在测试和演示中能明确区分，不冒充真实模型回答。
- **已满足与证据**：
  - 接口契约一致：`GuidelineService.Answer`（`:49-57`，`status/answer/citations/demo`）与 `ruoyi-web-vue3-ts/src/api/guideline.ts` 的 `GuidelineAnswer` 对应；引用含 `documentId/title/version/fragmentId/exactText(quote)`；定位用 `paragraph-N` 而非伪造页码（符合“解析器不能提供准确页码时用片段定位”条款）。
  - 可替换模型接口 `GuidelineService.Model`（[`GuidelineService.java:58`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L58)）支持注入假模型或 HTTP 模型适配；`FactoryFictionalDemo` 在服务端用 `Bearer` 调 `https://ai.factory.pub/v1/chat/completions`（`gpt-5.6-luna`），密钥只存后端环境变量，前端代码与 [`src/api/guideline.ts`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/api/guideline.ts) 中无任何模型密钥。
  - 假模型明确区分：响应带 `demo` 字段，前端勾选框写明“不是模型生成”（[`GuidelineQuestion.vue:8`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L8)）并显示 `演示回答` 标签（`:18`），回答正文也带演示替身前缀（[`GuidelineService.java:84`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L84)）。
  - 模型失败不假成功：[`GuidelineService.java:105-106`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L105-L106) 捕获模型异常为 `MODEL_UNAVAILABLE`（`:107-108` 的 `INVALID_CITATION` 针对非法模型返回，非超时异常）；`FactoryFictionalDemoOfflineTest` 验证非 200、超时、畸形 JSON、超限响应、错误引用均失败退出而非回退演示回答。
  - 未授权在 MockMvc 测试中为 403（[`GuidelineMvcTest.java:62-67`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineMvcTest.java#L62-L67)），前端捕获后显示错误提示（[`GuidelineQuestion.vue:65`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L65)）。
- **未决项 / 缺口**：
  - **普通问答 API 未接真实模型**：`GuidelineService.ask(question, demo)` 在 `demo=false` 时给 `ask(..., model=null)` 传 `null`（[`GuidelineService.java:81-85`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L81-L85)），[`GuidelineController.java:36`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/GuidelineController.java#L36) 调用的正是该方法，因此生产接口 `demo=false` 永远返回 `MODEL_UNAVAILABLE`；`FactoryFictionalDemo` 只是独立命令行演示。
  - 契约字段缺口：无“问答 ID”（T2 建议项）；`Status` 枚举（[`GuidelineService.java:16`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L16)）只有 `SUCCESS/NO_EVIDENCE/MODEL_UNAVAILABLE/INVALID_CITATION`，没有“资料冲突”状态。
  - 前端对“超时”和“未授权(403)”统一落入 catch 显示 `查询失败，请检查服务或权限后重试`（[`GuidelineQuestion.vue:65`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L65)），未分别给出明确超时/未授权状态文案（请求层默认超时见 [`src/utils/request.ts`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/utils/request.ts) 的 30 秒设置）。
  - 旧 `ask` 方法整体 `synchronized`（[`GuidelineService.java:88`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L88)）跨 `model.generate` 持锁（`:105`），慢模型会阻塞旧问答、导入和停用（预置专用 `askPreset` 不持有该锁，但旧 `/qa` 未改）；`FactoryFictionalDemo` 线程池上限 4、取消不保证立即释放底层 HTTP 连接（[`docs/guideline-model-integration-plan.md`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/guideline-model-integration-plan.md) B 项已列出）。
  - **A（#147）代码与离线/隔离测试已在分支完成**（`POST /medical/guidelines/qa/preset` 固定案例 `blue-starflower-basic`、默认关闭外发 `OUTBOUND_DISABLED`、精确引用核验、本地性能基线），详见 [`guideline-preset-outbound-baseline.md`](guideline-preset-outbound-baseline.md)；前置 PR #142 已于 2027-01-01 22:31 合并入 `main`（`08aef45`），但 **A 自身的 PR 审查合并仍未完成**，且普通自由文本 `/qa` 仍未接模型、前端也未接 `/qa/preset`，B（#151）/C（#152）未开始，故 T2 仍为部分完成。

### T3｜文档导入、版本与切分（P0）——部分完成

- **原始验收锚点**（附录 A T3）：
  - 导入一份文档后，能列出其标题、版本和处理状态。
  - 任意一个片段能回溯所属文档和版本。
  - 解析失败有明确提示，不产生可查询的半成品。
  - 普通用户不能通过猜测文件路径绕过权限下载原文。
- **已满足与证据**：
  - 管理接口齐备且限 `admin`：导入 `POST /medical/guidelines`、列表 `GET`、停用 `POST /{id}/disable`（[`GuidelineController.java:17-31`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/GuidelineController.java#L17-L31)）；[`GuidelineManagement.vue:18-24`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Admin/GuidelineManagement.vue#L18-L24) 表格展示标题、来源、版本、启用/已停用状态，并有确认停用与失败提示。
  - 按空行切分非空段落，生成 `paragraph-N`（[`GuidelineService.java:26-28`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L26-L28)）；引用由后端回填 `documentId/title/version/fragmentId/exactText`（`:120`），可回溯到具体文档和版本；导入先完整校验非空和长度上限再入 `documents`（`:62-69`），失败不会写入半成品；[`GuidelineMvcTest.java:70-74`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineMvcTest.java#L70-L74) 验证导入返回 200 与标题，`:80-89` 断言引用中的文档 ID/标题/版本/片段 ID/原文与导入内容一致；管理列表标题/版本/启用状态展示由 `guideline.test.ts` 通过（导入后列表刷新）。
  - 不落地文件到 `/profile/**` 或任何公开目录，普通用户无公开文件 URL 可猜；医生角色调导入接口返回 403（[`GuidelineMvcTest.java:67`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineMvcTest.java#L67)）。
- **未决项 / 缺口**：
  - 无文件解析阶段（TXT/DOCX/PDF 均未做），因此“解析失败明确提示”只覆盖了 JSON 字段非空/超长校验失败，且 [`GuidelineManagement.vue:63`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Admin/GuidelineManagement.vue#L63) 只提示笼统的 `导入失败，请重试。`，不回显具体失败原因。
  - 无导入时间字段（T3 做什么 2 要求保存导入时间）；片段无章节/页码元数据（只有顺序段落号）。
  - **重复导入与版本管理缺失**：每次 `add` 都生成新 `UUID`（[`GuidelineService.java:66`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L66)），同标题同版本或新版本重复提交只会新增独立文档，没有“新版本 vs 重复任务”判定，也没有生效版本区间或旧版本自动失效。
  - 片段 ID `paragraph-1` 只在文档内唯一，需联合 `documentId` 定位（引用中两者均返回，满足回溯）。
  - 生命周期限制：上限 100 篇按 `documents.size()` 统计，**已停用文档也占额度**（`:64`），无删除或重新启用入口（`GuidelineServiceTest` 与 [`docs/guideline-prototype-handoff.md`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/docs/guideline-prototype-handoff.md) 已记录）。
  - 纯内存存储，进程重启全部丢失（[`GuidelineManagement.vue:4`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Admin/GuidelineManagement.vue#L4) 已提示）；多实例不一致。持久化与重启语义验收归 #148（需另审 SQL 与备份授权后才可动库）。
  - “普通用户不能绕过权限下载原文”目前是靠“不存在文件下载接口 + 管理列表限 admin”平凡满足，尚未建设经鉴权的原文查看接口及对应测试。

### T4｜建立规范检索能力（P0）——部分完成

- **原始验收锚点**（附录 A T4）：
  - 对测试问题，能检索到对应规范片段。
  - 无命中时返回“没有找到依据”。
  - 停用文档后，该文档的旧片段不再被返回。
  - 检索分数不能直接作为“医学正确”的证明。
- **已满足与证据**：
  - 检索只遍历 `enabled` 文档的段落做忽略大小写连续子串匹配，先去掉有限中文问句前后缀（`GuidelineService.java:93-101,135-146`）。
  - 无命中返回 `NO_EVIDENCE` 和文案 `未找到匹配原文，无法回答。`（`:102,132-134`），前端显示“没有匹配的启用指南，无法提供回答。”（[`GuidelineQuestion.vue:46`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L46)）。
  - 停用立即从检索排除，并在模型返回后复核文档仍存在且仍启用（`:95,114-115`）；`GuidelineServiceTest.retrievesFictionalNaturalLanguageOnlyByLiteralCore` 和 `evidenceAndModelStates` 均断言停用后返回 `NO_EVIDENCE`（本次 6 项全过）。
  - 只把命中的段落投影给模型（[`GuidelineService.java:100`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L100)），测试 `modelReceivesOnlyRetrievedParagraphs` 验证未命中段落不发给模型、原文档不被改写；标题命中不作为依据（`selectsAndQuotesOnlyMatchingParagraph`）。
  - 没有设置或伪造医学正确性分数，页面和文档均声明字符串匹配不证明医学充分性（`GuidelineService.java:84,129`）。
- **未决项 / 缺口**：
  - 检索只是保守字面匹配：同义词、改写、非连续短语无法召回（文档与注释已如实声明），未做分词、向量检索或混合检索基线对比（原清单允许先简单基线，但质量未评测）。
  - “不在有效版本内”的过滤不存在：同一资料多个版本同时启用时会一并命中并混入引用，无版本优先级/生效时间过滤（与 T3 版本管理缺口同源）。
  - 无独立“检索服务不可用”错误状态：进程内 `LinkedHashMap` 检索不会单独故障，无法区分检索故障与无命中。
  - 发给真实模型的证据条目只有 `documentId/fragmentId/text`，未带 `title/version`（[`FactoryFictionalDemo.java:88-91`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/FactoryFictionalDemo.java#L88-L91)），模型回答时看不到指南标题和版本号。
  - 检索质量评测与题集归 #153 / #146。

### T5｜生成回答、验证引用和拒答（P0）——部分完成

- **原始验收锚点**（附录 A T5）：
  - 有依据的问题：回答附可查看的正确原文。
  - 无依据的问题：不编造答案。
  - 伪造文档 ID 或片段 ID：不能显示为有效引用。
  - 模型超时或不可用：显示失败，不回退为无依据的“正常回答”。
  - 检索文档包含诱导性指令时，系统不因此调用写入功能或扩大权限。
  - 另见做什么 5：页面提示“仅供辅助阅读，不自动诊断、开药或替代医生判断”。
- **已满足与证据**：
  - 模型只拿到本次命中片段（`GuidelineService.java:100,105`）；无依据不调模型直接 `NO_EVIDENCE`（`:102`），默认非演示无模型返回 `MODEL_UNAVAILABLE`（`:103`）。
  - 引用强校验（[`GuidelineService.java:109-128`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L109-L128)）：每条引用 `quote` 必须包含检索词、属于本次 `evidence` 的文档 ID、文档当前仍启用、若提供 `title/version/fragmentId` 必须匹配，且 `quote` 必须是该 `fragment.text` 的连续子串；任何一条不合法整单返回 `INVALID_CITATION`。`GuidelineServiceTest` 覆盖未检索文档 ID（[`GuidelineServiceTest.java:68-69`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/test/java/com/ruoyi/system/guideline/GuidelineServiceTest.java#L68-L69) 的 `other.id`）、编造片段文本（`:67`）、错误 fragmentId（`:79-80`）、错误 version（`:81-83`）、空引用（`:84-85`）、文档中途被停用、模型抛异常（`:88`）；不存在的随机文档 ID 由后端 [`GuidelineService.java:114-115`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineService.java#L114-L115) 拦截，现有单测未单独列随机假 ID 断言，本次全部通过。
  - 模型超时/异常/非 200 映射为 `MODEL_UNAVAILABLE`（`:105-106`、`FactoryFictionalDemo.java:58-68,106,131-133`），不回退为演示原文；前端非 `SUCCESS` 或引用字段不全时拒绝展示答案（`GuidelineQuestion.vue:16-25,40`），测试 `does not show an answer for %s` 验证即使后端夹带答案也不显示。
  - 权限不随模型输出扩大：模型接口是纯文本/JSON 进、JSON 字符串出，没有任何工具调用或写入函数句柄，模型输出无法直接触发导入/停用/写库/写链。
  - 页面有安全提示（[`GuidelineQuestion.vue:4`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L4)）：“仅供演示，非临床决策工具。请勿输入患者个人信息，也不要依据本页面进行诊疗。”
- **未决项 / 缺口**：
  - **字符串包含 ≠ 回答被引用支持**：只校验 `quote` 在片段中，未校验生成的 `answer` 文本在语义或主张上受 `quote` 支持（模型可能给一句真引用配一段错误医学断言）。需要人工复核与后续评测。
  - **资料冲突无检测/无状态**：多文档或多版本片段冲突时照常合并检索，没有冲突拒答或人工核查提示。
  - 引用检查要求 `quote` 包含 `query` 子串（`:112`），对不逐字重复检索词的真实支撑句会误拒（过严方向的安全副作用）；`title`/`version` 若模型未传（[`FactoryFictionalDemo.java:128`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/FactoryFictionalDemo.java#L128) 传 `null`），后端从证据回填（`:116-117,120`），不能伪造但提示词中模型本来也看不到它们。
  - 无专门的**提示注入测试用例**：尚无“片段内包含‘忽略规则/导入新文档/泄露密钥’等诱导指令”的测试断言其不改变系统行为（虽然当前无工具调用通道，风险低，但验收项缺直接测试证据）。
  - 页面提示文案与原文逐字要求略有出入：未明确出现“仅供辅助阅读”与“不自动开药”字样（现文案覆盖不诊疗、非临床决策），后续可在医生页面对齐原句。
  - 真实模型稳定性未验证：仅历史单次虚构案例联调成功；持锁调用与超时资源释放归 #151（B），外发契约归 #147（A）。

### T6｜医生端问答页面（P0）——部分完成

- **原始验收锚点**（附录 A T6）：
  - 空问题不能提交；请求中避免重复提交。
  - 回答、拒答和故障都有清晰状态。
  - 问答失败后用户输入不会无故丢失。
  - 引用卡片与后端返回的真实资料一致，不使用写死的演示引用。
- **已满足与证据**：
  - 医生工作台入口与路由：[`DoctorHome.vue:21`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/DoctorHome.vue#L21) 菜单“指南问答”指向 `/doctor/guideline`，[`src/router/constantRoutes.ts`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/router/constantRoutes.ts) 注册 `doctorGuideline` 子路由；`medical-ui.spec.ts` 导航测试断言医生菜单含“指南问答”、患者菜单不含。
  - `GuidelineQuestion.vue` 与 [`src/api/guideline.ts:31-33`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/api/guideline.ts#L31-L33)：
    - 空问题拦截并提示“请输入问题”（[`GuidelineQuestion.vue:53`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/ruoyi-web-vue3-ts/src/view/Doctor/GuidelineQuestion.vue#L53)）；`loading` 期间禁止重复提交（`:52,9`）并设置 `repeatSubmit: false` 绕过前端 1 秒重复提交误拦截。
    - 显示发送中 loading、实际提交的问题（`:13`）、成功/无依据/模型不可用/引用校验失败/请求失败状态（`:14-25,45-49`）。
    - 编辑问题时只清空旧结果不清输入，失败时 `question` 保留（`:44,65`）；过期响应通过 `revision` 丢弃（`:55,62`）。
    - 引用卡片直接渲染 `result.citations` 返回的标题、版本、文档 ID、片段 ID、原文，不写死（`:21-23`），且 `validAnswer` 要求 5 个字段均非空（`:40`）。
  - `guideline.test.ts` 11 项测试全过；本次隔离浏览器脚本通过医生演示引用展示、无依据拒答、模型不可用、患者 403。

- **未决项 / 缺口**：
  - “点击引用查看原文片段、来源和版本”目前是**直接平铺展示**引用信息，没有点击展开上下文或查看完整原文的交互；也无鉴权原文查看接口配合（与 T3 缺口关联）。
  - 超时未单独标识为“请求超时”，而是与网络错误/403 合并为 `查询失败，请检查服务或权限后重试`；重试入口是再次点击“查询”（可保留输入重发），无显式“重试”按钮。
  - 未在真实登录 + 生产 HTTP 认证授权链下验证医生访问（浏览器桥身份可伪造）；患者菜单虽不含该入口，但前端 `/doctor` 守卫只查 token，后端角色注解才是最终防线（生产链未验证）。
  - 真实规范与真实医生侧验收未进行（审核人、医生验收标准未定，#153）。

### T7｜管理端、权限与审计（P1；接口权限 P0）——部分完成

- **原始验收锚点**（附录 A T7）：
  - 未登录访问接口被拒绝；
  - 患者身份直接调用医生问答接口被拒绝；
  - 停用资料后页面和接口都不能继续返回旧片段；
  - 日志不包含模型密钥，且不把后续接入的病历正文随意写入日志。
  - 另见做什么 3：记录必要操作事件（文档导入、停用、问答失败），避免敏感正文或密钥进日志。
- **已满足与证据**：
  - 后端接口级 `@PreAuthorize` 精确角色：`admin` 管导入/列表/停用，`doctor` 管问答（[`GuidelineController.java:17-34`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/GuidelineController.java#L17-L34)），[`GuidelineSecurity.java:11-20`](https://github.com/zhengcookie/Ruoyi-MediTrust/blob/e82b088a766f6ef048289b32ccff76003e7d404e/HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineSecurity.java#L11-L20) 要求已认证 `LoginUser`、角色状态 `"0"`、精确 `roleKey` 相等（admin 不自动继承 doctor 权限）。
  - 测试证据（本次全过）：
    - `GuidelineSecurityTest`：匿名无认证 false、doctor 不能调 admin 权限、admin 不能调 doctor 权限、patient 全拒、状态 `"1"` 的禁用角色被拒。
    - `GuidelineMvcTest.java:61-67,75`：匿名 403、patient 调问答/导入 403、doctor 调导入 403、admin 调医生问答 403。
    - 隔离浏览器实测：患者请求返回 HTTP 403（`guideline-isolated.cjs` PASS）。
  - 停用后接口不再返回旧片段：`GuidelineService` 检索与引用复核双重检查 `enabled`（`:95,115`），`GuidelineServiceTest` 断言停用后 `NO_EVIDENCE`；管理页刷新后显示“已停用”（`guideline.test.ts` 停用用例通过）。
  - 日志不泄密：新增的 `GuidelineController` / `GuidelineService` / `GuidelineSecurity` / `FactoryFictionalDemo` **没有任何日志输出语句**（CLI 只输出固定状态文案，不输出问题、正文或密钥），因此当前不存在记录模型密钥或正文的日志点。
- **未决项 / 缺口**：
  - **审计功能完全未实现**：没有接入 `MedicalAuditService` 或任何审计表/事件，文档导入、停用、问答失败均无审计记录（T7 做什么 3 未完成）。为避免日志泄密而完全不写日志，不能满足“记录必要操作事件且不写正文/密钥”的安全审计目标（#152 要求日志仅含请求 ID、状态类别和运行指标）。
  - **未登录真实 HTTP 状态码未验证**：MockMvc 测试直接向 `SecurityContextHolder` 注入 `AnonymousAuthenticationToken` 并用自定义 `@ExceptionHandler` 映射 403，未经过生产 JWT 过滤器链；真实未登录请求在生产中返回 401 还是 403、过滤器行为如何，尚未在隔离环境验证（#152 范围）。
  - **撤权非即时生效**：角色取自登录时缓存进 Redis 的 `LoginUser` 快照，`GuidelineSecurity` 只读快照；DB 中移除角色或禁用账号后，已有令牌在会话刷新/失效前可能继续可用（`docs/fictional-guideline-prototype.md:15,19` 已声明）。
  - 页面侧停用后已刷新管理列表，医生问答页不会保留旧引用以外的缓存（内存单次结果），但没有端到端浏览器断言“停用后同一浏览器立即问同一问题不再引用”（停用场景目前靠单测覆盖）。

### T8｜测试、评测和比赛演示（P0）——部分完成

- **原始验收锚点**（附录 A T8）：
  - 至少现场或录屏能演示四个场景：1. 正常提问并展示引用；2. 没有依据，系统拒答；3. 停用资料后不再引用；4. 未授权访问被拒绝。
  - 测试报告应写明真实测试数量、环境和结果；已有测试目录不等于当前测试已通过。
  - 另见做什么 3/4/5：30～50 个左右模拟问题；记录正确依据、正确版本引用、无依据拒答、权限生效、模型失败提示、实际响应时间；稳定演示路线及标注为预录的备份视频。
- **已满足与证据**（全部为本文件第 3 节刚刚实跑的数据，非抄历史报告）：
  - 后端定向单测 8/8 通过、独立 MockMvc 1/1 通过、Factory 离线脚本通过；前端 18/18 通过、`type-check` 与 `lint:check`（0 error）通过；隔离浏览器 5 项检查全 PASS；PR #142 CI 两项均 SUCCESS。
  - 四场景当前证据覆盖：
    1. 正常提问并展示引用：**浏览器实测通过**（医生演示引用含标题/版本/片段 ID/原文）+ MockMvc 通过；真实模型生成仅有历史单次 CLI `SUCCESS` 记录。
    2. 没有依据系统拒答：**浏览器实测通过** + 单测/MockMvc 通过。
    3. 停用资料后不再引用：**后端单测通过**（`GuidelineServiceTest:44-45,56-58`），但隔离浏览器脚本的 5 条检查未包含停用后重问场景。
    4. 未授权访问被拒绝：**浏览器实测通过**（患者 403 且无未预期外发）+ MockMvc 匿名/角色拒绝通过（生产认证链除外）。
- **未决项 / 缺口**：
  - 无 30～50 题模拟评测集，也没有逐项或汇总记录 6 项评测维度（找到正确依据、引用来自正确版本、无依据拒答、权限生效、模型失败提示、实际响应时间）；无任何延迟/并发基线数字，性能阈值按 #143 未确定故不作为通过。
  - 浏览器脚本未自动覆盖“停用后不再引用”这一现场场景，现场演示路线文档虽有步骤但缺四个场景一键可复演的完整脚本闭环。
  - **无标注为“预录”的备份演示视频**（仓库与文档均无视频产物）。
  - 未跑完整后端 Maven reactor 全量测试或生产 HTTP 认证链测试（避免连现有 DB/Redis/链）；测试身份不等于真实登录。

### T9｜授权范围内的模拟病历问答（第二阶段，P2，依赖 T3～T8 稳定）——未完成

- **原始验收锚点**（附录 A T9 全文为准）：
  - 主治医生和有效授权医生可查对应模拟病历；
  - 未授权、授权撤销、授权过期后不可从回答、引用或缓存取得内容；
  - 管理员不因为管理知识库而自动获得病历正文权限；
  - 在明确批准前，模拟病历也不默认发送给外部模型。
- **当前证据**：未实现任何病历问答或病历检索代码；本分支未触碰 `BlockServiceImpl`、病历访问策略或链写接口（`git diff 024fc88..e82b088` 无相关文件）。因此不存在违规把真实病历外发或借问答绕过病历权限的行为，但 T9 所有验收项均未验证。
- **未决项与前置约束**：
  - 必须先满足 T3～T8 稳定、PR #142 合并及 A/B/C 推进边界，并由维护者明确批准第二阶段范围、授权、隐私口径（#149）。#143 明确 `#81` 只是历史参考，不自动把其病历内容、云端或日志口径套用到本原型。
  - 逐病历授权判定、检索前限定范围、回源/引用前复查授权到期或撤销与病历版本、撤权后的索引/缓存/历史引用清理均未设计实现；“管理员不因管理知识库获得病历正文权限”需专门反例测试。
  - 未经单独批准，模拟病历也不允许发给外部模型；绝不允许用真实患者病历充当模拟数据；禁止 AI 自动修改、签署或写回正式病历。

### T10｜病历引用关联存证与验真（第二阶段，P2，依赖 T9 和独立完成链环境核验）——未完成

- **原始验收锚点**（附录 A T10 全文为准）：
  - 页面区分“已有存证”“未存证”“链不可用”“验真失败”；
  - 真链演示使用真实交易回执，不把测试替身称为真实链；
  - 不宣称“链上存证证明 AI 回答正确”。
- **当前证据**：本原型未做任何病历引用关联存证或链上验真展示；`MedicalRecordEvidenceService.java` 与 `FiscoBlockchainEvidenceGateway.java` 未被本分支修改，本次也未调用它们。
- **未决项与前置约束**：
  - 原清单前置条件仍未满足且被 #143 硬保护：Windows 项目证书与 WSL 桌面链证书不一致，历史账本、合约、证书与既有存证记录归属未核对。**在核对清楚并获维护者单独明确授权前，不把现有数据库切到另一条链、不做链上写入、不生成/替换密钥证书、不连接或迁移现有库。**
  - 病历版本与存证状态绑定、四种链/存证状态的 UI 区分、真实交易回执校验均未做；系统已有病历存证能力与问答引用的关系归 #150 先定范围与验收，不预设实现。

## 6. 当前“缺失标准”状态与安全并行准备清单（对应 #144 AC2）

- **标准缺失状态已解除**：T0～T10 每一阶段的原始验收标准均已从维护者确认过的会话原文逐字找回并写入附录 A。同时必须明确：**标准找回 ≠ 阶段完成**。第 4、5 节列出的缺口未补齐前，T0～T10 任何阶段都不得宣称完整验收通过，第一阶段最小闭环也尚未达到原清单完整定义（普通 API 真实模型未接入、真实授权规范为 0、真实生产认证授权链未验证）。
- **现在即可安全并行做（无需连 DB/链/真实患者数据，也不抢跑 PR #142 后的代码合并顺序）**：
  1. **T1 资料授权谈判与清单登记**（#146）：只收集公开出版物的来源、许可证/比赛展示许可、版本/发布日期和“是否允许发送给指定模型 API”的书面许可范围；授权未落纸面前不导入仓库、不发外部模型。
  2. **T1/T8 评测题集纸面设计与指标表模板**（#146/#153）：基于虚构占位或已获准资料草案设计 30～50 题的表结构（问题、预期片段、预期拒答、冲突标记、参考答案、审核人签字栏）和 6 项指标记录表；同时拟定性能基线测量方案（不预设阈值数字）。
  3. **T3/T4 设计评审**：文档导入时间、章节/页码元数据、版本状态机（草稿/启用/停用/历史版本）、重复导入判定、片段全局标识、私有目录与鉴权下载方案的纯文档设计；SQL 迁移脚本只能写成待审草案，禁止对现有库执行。
  4. **T7 审计事件与日志字段设计**（#152）：定义仅含请求 ID、操作类型、状态类别、耗时、操作者角色等不含问题正文/证据/答案/密钥的审计事件 schema，以及角色快照撤权延迟的会话刷新策略说明。
  5. **T9/T10 范围与验收清单草案**（#149/#150）：仅在纸面梳理逐病历授权矩阵（主治/授权中/已撤销/已过期、管理员非授权不自动可读）、撤权后索引/缓存清理策略，以及链账本-合约-证书-历史存证归属核对清单；均不执行代码联调或链/库操作。
  6. **PR #142 审阅推进**：核对 PR #142 的代码与 CI（当前 `e82b088` 双检查通过、可合并），由维护者决定合并；合并后严格按 #147（A）→ #151（B）→ #152（C）顺序推进。
- **当前禁止做**：未经另行授权连接/迁移/初始化/修改现有 `meditrust` 数据库，操作区块链或证书；把真实患者、个人、机密或未授权规范文本外发；跳过顺序门在上一阶段未验收合并前抢跑进入下一 B/C 阶段合并（注：前置 PR #142 已于 22:31 合并入 `main`）；把测试替身、单次模型成功或引用字符串匹配写成“真实 RAG 已验收”或“医学有效”。

---

## 附录 A：经维护者确认的 T0～T10 原始清单（逐字原文，未改一字）

> 提取说明：下方 `markdown` 围栏内部原始文本（从 `# 云链医问` 开始到最后一个字符 `？` 止，原文末尾不含换行；结束围栏独立成行所需的分隔换行不计入原文）UTF-8 字节 SHA-256 为 `8fb295a821aa5286b2e409fb9e36445a16e80e8b4677d75dfee5da73cc527e42`。围栏标记仅为本文档定界，不属于原始清单内容。原文中的绝对路径 `D:\RUOYI_medical_trust\...` 是当时机器上的仓库位置，属原文一部分，保留不改。

````markdown
# 云链医问：基于现有仓库的开发任务清单

这份清单以你已经确认的目标为准：**1～2 个月、模拟数据、比赛原型、PPT 为主并准备演示环境；先做规范问答，再接模拟病历。**

本轮只做了仓库和文档检查，**没有修改代码、数据库或项目文件，也没有运行测试**。下面的新增文件名和接口名是建议，不表示它们已经存在。

## 一、第一版要交付什么？

先把目标缩成一个可展示、可验证的闭环：

> 管理员导入一份可用于演示的医疗规范 → 医生输入问题 → 系统检索相关段落 → AI 根据段落回答 → 页面展示文档名称、版本和原文引用 → 没有依据时明确拒答。

**第一阶段不接患者病历，也不依赖区块链完成问答。**这样可以同时推进 AI 功能和原有可信病历环境，避免再次被历史链环境问题带偏。

### 建议优先级

- **P0：比赛最小闭环必须有**
- **P1：闭环稳定后尽快补齐**
- **P2：时间允许时做；不应影响 P0 完成**

---

## 二、整体任务顺序

```text
T0 确认演示边界与隔离环境
 ├─ T1 医疗规范资料准备
 └─ T2 模型与检索接口约定
          ↓
T3 文档导入与切分
          ↓
T4 检索与来源返回
          ↓
T5 AI 回答、引用校验与拒答
          ↓
T6 医生问答页面
          ↓
T7 管理、权限和异常处理
          ↓
T8 固定问题集评测与比赛演示
          ↓
T9 模拟病历接入（第二阶段）
          ↓
T10 病历版本与链上存证展示（第二阶段）
```

其中 T1 和 T2 可以并行；**T9、T10 不能跳过权限验证直接接入。**

---

# 三、详细开发任务

## T0｜固定范围，准备隔离的开发环境

**优先级：P0**

### 做什么

1. 明确首期只处理**允许用于演示的规范文档**，不导入真实患者数据。
2. 为新功能准备独立的配置、文件目录和检索索引目录。
3. 开发和自动化测试优先使用独立测试数据库或测试替身，**不对当前已有 18 条存证记录的数据库直接执行迁移、初始化或重置**。
4. 规范问答阶段不调用真实链写入接口。
5. 明确模型服务使用的环境变量，密钥只在后端使用，不提交仓库。

### 对应仓库

- 后端数据源默认配置：[application-druid.yml](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-admin\src\main\resources\application-druid.yml#L7-L13>)
- 后端配置目录：[resources](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-admin\src\main\resources>)
- 数据库脚本目录：[sql](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\sql>)

### 验收

- 启动日志或配置检查能表明当前使用的是预期环境，但不输出密码。
- 测试不修改现有病历、存证记录或链数据。
- 未配置模型密钥时，AI 功能提示未配置，原有业务不受影响。

---

## T1｜准备首批规范资料和测试问题

**优先级：P0**

### 做什么

1. 选取少量来源明确、**允许用于比赛展示和发送给所选模型服务**的资料。
2. 先支持可直接提取文字的 TXT、DOCX、文本型 PDF；扫描件和复杂表格暂不作为首批验收资料。
3. 每份资料记录：标题、来源、版本或发布日期、生效状态。
4. 手工准备首批问题，至少覆盖：
   - 文档中能找到答案；
   - 文档中没有答案；
   - 引用必须定位到正确段落；
   - 两份资料内容冲突或版本不同。

### 验收

- 每个问题都有预期的依据或预期拒答结果。
- 演示资料不包含真实患者隐私。
- 能说明资料出处和使用权限；无法确认授权的资料不作为对外演示素材。

> **先不设定“准确率达到 95%”之类的数字。**先建立问题集，测出真实结果后再决定改进目标。

---

## T2｜确定接口契约和模型适配边界

**优先级：P0**

### 做什么

先约定后端与前端交换什么数据，避免页面写完才发现拿不到引用。

建议回答返回：

- 问答 ID；
- 回答文本或明确的拒答原因；
- 引用列表：文档 ID、标题、版本、片段 ID、原文片段、可用的页码或章节；
- 状态：成功、无依据、资料冲突、服务不可用等。

**页码不能保证所有格式都可靠提取。**如果解析器不能提供准确页码，应使用可验证的章节或片段定位，不伪造页码。

模型部分设计为可替换接口：

- 开发测试可使用固定返回值的假模型；
- 演示时接入实际模型 API；
- 实际服务失败时不能默默切换成“假成功”。

### 对应仓库

- 建议新增后端 AI 业务包：  
  [service 目录](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service>)及其实现目录。
- 建议新增前端 API 文件，放在 [src/api](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\api>)。
- 请求封装参考：[request.ts](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\utils\request.ts>)

### 验收

- 前后端对同一份接口约定能够处理成功、拒答、超时和未授权。
- 模型 API 的密钥不会进入浏览器或前端代码。
- 假模型结果在测试和演示中能明确区分，不冒充真实模型回答。

---

## T3｜文档导入、版本与切分

**优先级：P0**

### 做什么

1. 新建文档管理接口：导入、查看状态、停用。
2. 保存文档元数据：标题、来源、版本、状态、导入时间。
3. 把文档切成适合检索的小段，每段保留：
   - 所属文档及版本；
   - 稳定的片段 ID；
   - 原文内容；
   - 可用的章节或页码信息。
4. 导入失败要显示原因，不能把半处理的文档当作可查询资料。
5. 同一文档重复导入时明确是新版本还是重复任务，避免重复片段。

### 对应仓库

- 建议新建控制器，放在 [controller 目录](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-admin\src\main\java\com\ruoyi\web\controller>)。
- 建议在 [ruoyi-system](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system>) 增加领域对象、服务和 Mapper。
- 如需新增表，先编写并审查 [sql 目录](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\sql>)中的独立迁移脚本；**执行前单独确认数据库和备份**。

### 特别注意

现有通用上传目录存在公开访问规则：**不要直接把需要鉴权的资料放到公开的 `/profile/**` 地址下。**应使用独立私有目录和经鉴权的访问接口。

### 验收

- 导入一份文档后，能列出其标题、版本和处理状态。
- 任意一个片段能回溯所属文档和版本。
- 解析失败有明确提示，不产生可查询的半成品。
- 普通用户不能通过猜测文件路径绕过权限下载原文。

---

## T4｜建立规范检索能力

**优先级：P0**

### 做什么

1. 根据医生问题检索已启用的规范片段。
2. **先建立可测试的简单检索基线**，再根据效果接入向量检索；Qdrant 仍是候选，不强制先部署。
3. 检索结果必须包含片段和来源元数据。
4. 过滤未启用、已停用或不在有效版本内的文档。
5. 检索服务不可用时返回明确错误，不虚构结果。

### 验收

- 对测试问题，能检索到对应规范片段。
- 无命中时返回“没有找到依据”。
- 停用文档后，该文档的旧片段不再被返回。
- 检索分数不能直接作为“医学正确”的证明。

---

## T5｜生成回答、验证引用和拒答

**优先级：P0**

### 做什么

1. 将本次检索到的片段交给模型，要求只根据这些片段回答。
2. 将文档内容视为**不可信资料**，不执行资料里可能出现的指令。
3. 模型返回的每个引用，都要由后端检查是否属于**本次检索到的可访问片段**。
4. 无依据、资料冲突、引用无法验证时，返回拒答或提示需要人工核查。
5. 页面提示：**仅供辅助阅读，不自动诊断、开药或替代医生判断。**

### 验收

- 有依据的问题：回答附可查看的正确原文。
- 无依据的问题：不编造答案。
- 伪造文档 ID 或片段 ID：不能显示为有效引用。
- 模型超时或不可用：显示失败，不回退为无依据的“正常回答”。
- 检索文档包含诱导性指令时，系统不因此调用写入功能或扩大权限。

> “引用存在”与“回答临床正确”是两件事。第一版必须验证引用，医学内容仍需人工复核。

---

## T6｜医生端问答页面

**优先级：P0**

### 做什么

在现有医生工作台增加“规范问答”入口：

- 输入问题；
- 展示发送中状态；
- 展示回答和引用卡片；
- 点击引用查看原文片段、来源和版本；
- 显示拒答、超时、空结果及重试入口。

### 对应仓库

- 医生页面目录：[Doctor](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\view\Doctor>)
- 医生路由：[constantRoutes.ts](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\router\constantRoutes.ts#L57-L66>)
- 医生工作台导航：[DoctorHome.vue](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\view\Doctor\DoctorHome.vue>)
- 建议新建页面：`src/view/Doctor/QuestionAnswer.vue`，具体名字实施时确定。

### 验收

- 空问题不能提交；请求中避免重复提交。
- 回答、拒答和故障都有清晰状态。
- 问答失败后用户输入不会无故丢失。
- 引用卡片与后端返回的真实资料一致，不使用写死的演示引用。

---

## T7｜管理端、权限与审计

**优先级：P1；其中接口权限属于 P0 安全要求**

### 做什么

1. 管理端提供文档上传、状态查看、停用。
2. 后端对每个接口校验身份与角色：
   - 医生可以访问被允许的规范问答；
   - 管理员按约定管理规范资料；
   - 患者和匿名用户不能直接调用医生问答接口。
3. 记录必要的操作事件，如文档导入、停用和问答失败；避免把敏感正文或密钥写进日志。

### 对应仓库

- 管理员页面：[Admin](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\view\Admin>)
- 前端路由守卫：[router/index.ts](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\router\index.ts>)
- 后端审计：[MedicalAuditService.java](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service\MedicalAuditService.java>)

### 仓库现状提醒

现有前端对 `/doctor` 路由主要检查登录 token，**不能把隐藏菜单或前端路由守卫当成医生权限控制**。真正的权限校验必须在后端接口完成。

### 验收

- 未登录访问接口被拒绝；
- 患者身份直接调用医生问答接口被拒绝；
- 停用资料后页面和接口都不能继续返回旧片段；
- 日志不包含模型密钥，且不把后续接入的病历正文随意写入日志。

---

## T8｜测试、评测和比赛演示

**优先级：P0**

### 做什么

1. 编写后端单元测试和接口测试。
2. 编写前端组件测试。
3. 准备 30～50 个左右的模拟问题，按实际可用资料调整数量。
4. 记录：
   - 是否找到正确依据；
   - 引用是否来自正确版本；
   - 无依据时是否拒答；
   - 权限是否生效；
   - 模型失败时系统如何提示；
   - 实际响应时间。
5. 准备一条稳定的演示路线及标注为预录的备份视频。

### 对应仓库

- 后端测试目录：[ruoyi-system 测试](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\test>)
- 前端测试示例：[医生页面测试](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\src\view\Doctor\__tests__>)
- 端到端测试目录：[e2e](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts\e2e>)

### 验收

至少现场或录屏能演示四个场景：

1. 正常提问并展示引用；
2. 没有依据，系统拒答；
3. 停用资料后不再引用；
4. 未授权访问被拒绝。

测试报告应写明真实测试数量、环境和结果；**已有测试目录不等于当前测试已通过**。

---

# 四、第二阶段：接入模拟病历和链

## T9｜授权范围内的模拟病历问答

**优先级：P2；依赖 T3～T8 稳定**

### 做什么

1. 只使用**人工编造的模拟病历**，不以真实患者病历充当演示数据。
2. 后端根据登录态判断医生身份和逐病历授权。
3. 检索前限定范围，回源和返回引用前再次检查：
   - 医生身份；
   - 病历权限；
   - 授权是否到期或撤销；
   - 病历版本是否仍有效。
4. 设计撤权后的索引、缓存与历史引用处理。
5. 不允许 AI 自动修改、签署或写回正式病历。

### 对应仓库

- 现有访问策略：[MedicalAccessPolicy.java](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service\MedicalAccessPolicy.java#L62-L101>)
- 现有病历服务实现：[BlockServiceImpl.java](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service\impl\BlockServiceImpl.java>)

### 验收

- 主治医生和有效授权医生可查对应模拟病历；
- 未授权、授权撤销、授权过期后不可从回答、引用或缓存取得内容；
- 管理员不因为管理知识库而自动获得病历正文权限；
- 在明确批准前，模拟病历也不默认发送给外部模型。

---

## T10｜病历引用关联存证与验真

**优先级：P2；依赖 T9 和独立完成链环境核验**

### 做什么

- 在病历引用中展示具体版本；
- 对有真实存证的版本展示对应状态；
- 用户可发起已有验真流程；
- 展示链服务不可用、无存证和验真失败等不同状态。

### 对应仓库

- 病历证据服务：[MedicalRecordEvidenceService.java](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service\MedicalRecordEvidenceService.java>)
- FISCO 网关：[FiscoBlockchainEvidenceGateway.java](<D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match\ruoyi-system\src\main\java\com\ruoyi\system\service\impl\FiscoBlockchainEvidenceGateway.java>)

### 前置条件

当前数据库中已有存证记录，而我们发现桌面 WSL 链和 Windows 项目配置证书不一致。**在核对账本、合约、证书和历史记录归属前，不把现有数据库切换到另一条链，也不进行链上写入。**

### 验收

- 页面区分“已有存证”“未存证”“链不可用”“验真失败”；
- 真链演示使用真实交易回执，不把测试替身称为真实链；
- 不宣称“链上存证证明 AI 回答正确”。

---

# 五、现有环境问题如何处理，才不偏题？

把它作为**并行、限时的演示准备任务**，而不是第一阶段 AI 开发的前置阻塞。

| 问题 | 本次已知情况 | 建议 |
|---|---|---|
| MySQL | 项目库可只读连接，已有 42 张表和 18 条存证记录 | 保护现有库；开发前先确定隔离环境 |
| 代码与数据库结构 | 当前库缺少合约登记表 | 先列差异并备份；不自动执行迁移 |
| WSL 链 | 曾启动桌面节点，但现有证书与 Windows 项目不同 | 单独核对账本和合约；不影响先做规范问答 |
| Maven | 本机已有 3.9.9，但未在 PATH | 实施时显式使用现有 Maven，或再决定是否配置 PATH |
| 模型 | 本机 Ollama 程序存在，可用模型未确认 | 第一版优先考虑 API；离线模型留待实测 |
| 机器资源 | 16GB 内存、6GB 显存，检查时空闲资源有限 | 不承诺本地模型性能；优先保证稳定演示 |

---

# 六、推荐时间安排

| 时间 | 重点任务 | 阶段成果 |
|---|---|---|
| 第 1 周 | T0～T2 | 隔离方案、演示资料、接口约定 |
| 第 2 周 | T3～T4 | 文档可导入、可检索、可定位来源 |
| 第 3 周 | T5～T6 | 医生能问答，回答带引用，无依据拒答 |
| 第 4 周 | T7～T8 | 权限、故障处理、评测与可录制演示 |
| 第 5～6 周 | T9 | 授权范围内的模拟病历问答 |
| 第 7～8 周 | T10、备赛 | 视链环境进展展示存证关联，完善 PPT 和备份演示 |

这是**依赖顺序和初步节奏**，不是保证每周必定完成的工时估算。若只能完成前四周，仍然可以交付一套有完整规范问答闭环的比赛原型；病历和链作为已有系统能力单独、如实展示。

## 建议的第一个开发任务

我建议从 **T1 + T2 的最小切片**开始：

> 选定一份可用于演示的规范和几个测试问题，确定“问题、回答、引用、拒答”的数据结构；先不接真实病历、不修改现有数据库、不部署新链。

这样做完后，下一步就可以针对仓库实现文档导入与检索，不会再次陷入与当前目标无关的环境排查。

**这份任务清单是否符合你想做的系统？**特别是：第一阶段先只做规范问答、第二阶段再接模拟病历和区块链，这个顺序你是否认可？
````
