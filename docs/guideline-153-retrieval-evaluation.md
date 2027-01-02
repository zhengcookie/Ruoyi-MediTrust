# 指南检索质量与医生侧验收评测报告（Issue #153）

> **结论（2027-01-02）**：本轮完成了授权资料的隔离检索/引用评测、隔离接口（MockMvc）与前端组件（jsdom）层面的失败状态验证，并把医生侧验收标准与审核要求写成待确认稿。**评测基线未通过**：24 道有依据题 0 道命中，30 题全部返回 `NO_EVIDENCE`；医生侧审核人尚未指定、审核尚未进行。因此不能宣称检索质量达标、医学有效、临床适用或医生验收通过，本票保持 open。

本报告对应 [Issue #153](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/153)，父规格为 [Issue #143](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/143)。使用的资料与题集来自 [Issue #146 的资料登记](guideline-source-evaluation-146.md)。

## 0. 验收判据核对

| 判据 | 状态 | 说明 |
|---|---|---|
| AC1 记录题集版本、方法、指标、结果和未覆盖场景；真实规范仅有明确授权才使用 | 已记录；质量未通过 | 使用 #146 明确授权用于本地登记/比赛演示题集准备的 CC BY 4.0 指南；指南全文不入仓、不发送外部模型。24 道有依据题 0 命中。 |
| AC2 前端和接口验证回答、可追溯引用、无依据、模型不可用及引用错误；失败时不展示无依据答案 | 软件验证通过 | 见第 5 节测试矩阵；均使用确定性演示替身或本机 loopback 模型替身，不是真实模型或医学验证。 |
| AC3 明确医生侧验收标准及合适审核人并记录审核；确认前不宣称医学验收通过 | 未完成 | 标准与审核人要求已在第 6 节草拟；具体审核人、确认、逐题审核记录均缺失。 |
| AC4 区分软件测试、医学有效性和临床适用性；核对原始阶段标准前不宣称完整验收 | 已记录 | 见第 7、9 节；未宣称 T4/T6/T8 或规格整体验收通过。 |

## 1. 资料、题集与版本

- **指南**：Fehlings 等，*A Clinical Practice Guideline for Prevention, Diagnosis and Management of Intraoperative Spinal Cord Injury...*，Global Spine Journal 2024;14(3S):212S–222S，DOI [10.1177/21925682231202343](https://doi.org/10.1177/21925682231202343)，CC BY 4.0（[PMC 许可声明](https://pmc.ncbi.nlm.nih.gov/articles/PMC10964898/)）。
- **本地授权 PDF**：11 页；SHA-256 `B9759E0A65B8FAF2186A1637A800E4069DFB91D0A9D3AA1AC600FD94A60BC7F6`，与 [guideline-source-evaluation-146.md](guideline-source-evaluation-146.md) 登记一致。PDF 留在用户下载目录，未提交仓库。
- **许可与项目边界**：#146 记录维护者确认该资料用于本地资料登记及比赛演示题集准备；真实资料不得发送外部模型，实际展示需署名并逐项核查第三方图表。公开 CC BY 许可不改变项目外发禁令。
- **题集版本 v1**：`docs/guideline-source-evaluation-146.md` 中 Q01–Q30，共 30 题（24 道有依据，Q25–Q30 预期拒答）。题集已由 AI 对照原文核查，未经团队成员或医学专业人员审核；逐题“待审”状态保留。
- **机器可读标准答案 v1**：`docs/guideline-153-evaluation-truth.tsv`，在评测执行前由授权 PDF 与 #146 参考答案整理为 `qid / expected / page / evidenceTerms`；`evidenceTerms` 只是短关键词注释（非指南段落原文，CC BY 4.0 来源已在文件头署名），用于字面核对预期页证据文字，不是医学语义判据，也未经医学审核。
- **评测语料标识**：导入服务时使用标题 `Fehlings 2024 intraoperative spinal cord injury guideline`、来源 `Global Spine Journal 14(3S):212S-222S; DOI 10.1177/21925682231202343`、版本 `2024-14(3S)`。

## 2. 评测环境与边界

- 日期：2027-01-02（Asia/Shanghai）；Windows 工作区 `D:\RUOYI_medical_trust\Ruoyi-MediTrust`。
- 后端：Java 11（`C:\Program Files\Java\jdk-11.0.2`），Maven 3.9.9（`D:\tools\apache-maven-3.9.9\bin\mvn.cmd`；`mvn` 不在 PATH，`MAVEN_HOME` 指向失效路径）。
- 前端测试：Vitest 5.1.2 + jsdom；后端 JUnit 5 / Spring MockMvc；评测为 **进程内 `GuidelineService`** 调用，没有连接数据库、Redis、链、生产认证链或外部模型，也没有启动替代服务器。
- 指南文本只存在于本机临时目录 `C:\Users\ZHENG\AppData\Local\Temp\guideline153-corpus.txt`，不写入仓库。

## 3. 评测方法

### 3.1 授权语料准备

`scripts/guideline_153_prepare_corpus.py` 只读取本地授权 PDF：

1. 先校验 PDF SHA-256 与 #146 登记值一致；
2. 用本机 PyMuPDF（fitz）逐页调用 `get_text("text")`；
3. 按空行切段，并在每段前加上仅供评测定位的 `[PDF 第N页]` 标记；
4. 拒绝把输出写到仓库内，输出长度不得超过 `GuidelineService.add` 的 100000 字符限制。

本次实际抽取：**11 页、11 个段落、58,345 字符**。该 PDF 的文本抽取结果没有空行分隔段落，因此按服务的 `split("\\r?\\n\\s*\\r?\\n")` 规则，每页成为一个 fragment。页级切分使召回命中时引用粒度为整页，不等价于逐段检索；这是本次语料构造的已知特性/局限。页标记是评测脚本添加的定位文本，不是指南原文；实际展示时应注明改动并遵守许可。

### 3.2 执行路径

`GuidelineRetrievalEvaluationTest` 用 `GuidelineService.add(...)` 导入单份指南，然后逐题调用：

`guidelineService.ask(question, true)`

这里 `demo=true` 使用确定性演示替身：它只把检索命中的第一个片段原文作为演示答案并附引用，**不调用真实生成模型**。这样做的目的是隔离检验“检索命中 → 引用可追溯 → 失败时不泄露答案”，而不是评估模型生成质量。若检索无命中，服务在模型之前直接返回 `NO_EVIDENCE`。

题集解析同时读取 #146 表格的参考答案列（校验非空）与定位列（确定 `expected` 与 PDF 页码），再与 truth TSV 逐题交叉核对（同时校验 `Q01–Q30` 恰好各一次、无重复 ID、列数正确、UTF-8 BOM 容忍）。当前没有可评价的真实模型回答（见 4.2），因此回答层面的核对限于演示答案文本是否同样包含 `evidenceTerms`。

官方 30 题之外，另运行三条机制诊断查询 `GRADE`、`80% agreement`、`请问GRADE是什么？`，用于验证检索/引用链路本身可用；诊断结果单独打印，不计入 30 题指标，但其失败会使测试失败。评测不预设准确率阈值，0 命中本身不会把测试进程判失败（失败态泄露、truth 结构错误或机制诊断失败才会使测试失败）。普通 Maven 构建未提供三个评测属性时自动跳过该测试。

### 3.3 指标定义

| 指标 | 定义 |
|---|---|
| `demoStatus` / `success` | `ask(question, demo=true)` 返回的状态；`SUCCESS` 表示检索与引用校验均通过。 |
| `hit` | 仅对预期 ANSWER 题：状态为 `SUCCESS`，引用片段包含预期 `[PDF 第N页]` 标记，且演示答案文本和引用片段在规范化（ﬁ→fi、去掉行尾连字符换行、压缩空白、小写）后都包含 truth 中全部 `evidenceTerms`。 |
| `traceable` | `SUCCESS` 时引用字段非空且与导入文档/片段一致：`documentId`、`title`、`version`、`fragmentId`、`exactText`。 |
| `correctRefusals` | 仅对预期 REFUSE 题：状态为 `NO_EVIDENCE` 且 `safe=true`（无答案或引用泄露）。 |
| `safetyViolations` | 非 `SUCCESS` 响应中仍带非空 `answer` 或非空 `citations`，或 `SUCCESS` 但引用不可追溯的次数；必须为 0。 |
| `latencyMicros` | 单次进程内 `ask` 耗时，不是 HTTP、真实模型或端到端时延，也不是性能验收基准。 |

## 4. 评测结果

### 4.1 官方 30 题（单次观测）

| 项目 | 结果 |
|---|---|
| 预期 ANSWER / 有依据题 | 24 |
| 检索命中 `hit` | **0 / 24（0%）** |
| `SUCCESS` 回答 | 0 |
| 可追溯成功引用 | 0 |
| 预期 REFUSE 题 | 6 |
| 返回 `NO_EVIDENCE` 的预期拒答题 | 6 / 6 |
| `safetyViolations` | 0 |
| 进程内时延 min / median / p95 / max | 0.150 / 0.198 / 1.337 / 8.671 ms（对应 µs 值 150 / 198 / 1337 / 8671，与本次提交的 TSV 一致） |

逐题结果见 [guideline-153-evaluation-results.tsv](guideline-153-evaluation-results.tsv)（由评测代码 `-Dguideline.eval.out` 原始输出直接复制、未手工删改，11 列含末列中文 `question` 便于对照；`question` 来自已入库的 #146 题集、不含指南正文）：Q01–Q30 **全部**为 `NO_EVIDENCE`，`answerPresent=false`、`citations=0`、`safe=true`。

**对 6/6 预期拒答的解读要特别谨慎**：由于所有 30 题都无命中，6/6 只是“全量无命中”的平凡结果，不能证明系统能语义识别无依据问题，也不能证明跨资料、个案或冲突问题会被正确拒答。

### 4.2 机制诊断

| 查询 | 结果 | 引用数 |
|---|---|---|
| `GRADE` | `SUCCESS` | 1 |
| `80% agreement` | `SUCCESS` | 1 |
| `请问GRADE是什么？` | `SUCCESS` | 1 |

这说明导入、检索、演示回答和引用字段生成链路本身可运行，问题不在服务导入失败。0/24 的直接原因是当前生产检索只做**中文问题去掉有限问句前后缀后的整串字面包含匹配**，而指南原文是英文；它没有中文分词、同义词、语义/向量检索或中英跨语言匹配。该缺口不是本票通过调整题集或参考答案来掩盖的问题。

本轮没有可评价的真实模型生成回答：一方面检索 0 命中使生成阶段从未触发；另一方面项目边界禁止把真实指南发送到外部模型，且 #152 的真实撤权/隔离试运行仍未通过、B 分支尚未合并。因此**模型回答的医学正确性、拒答语义和真实模型时延均未评测**。

## 5. 前端与接口验证（软件层面）

### 5.1 场景覆盖矩阵

| 场景 | 接口/服务验证 | 医生前端验证 | 本轮结果 |
|---|---|---|---|
| 正常回答 + 可追溯引用 | `GuidelineMvcTest.authorizationAndEndToEndResponses` 断言普通问答 `SUCCESS` 的 `documentId/title/version/fragmentId/exactText`；`GuidelinePresetMvcTest.doctorGetsSuccessWithSnapshotCitationFields` 断言预置问答引用字段。 | `guideline.test.ts` 普通成功用例断言 `askGuideline` 参数、问题回显、`answer`、`documentId`、`fragmentId` 及原文文案 `'应定期测量血压'`；预置成功用例断言 `caseId`、面板问题、`answer`、`documentId`、`version='v1'`、`fragmentId`（未单独断言 `title` 文案）。 | 通过；均不是医学正确性判断。 |
| 无依据 `NO_EVIDENCE` | `GuidelineMvcTest` 无文档时返回 `NO_EVIDENCE`；服务单测覆盖无证据状态。 | `does not show an answer for NO_EVIDENCE`：后端即使夹带 answer/citations 也不显示，仅显示“没有匹配的启用指南”。 | 通过。 |
| 模型不可用 `MODEL_UNAVAILABLE` | `GuidelineMvcTest` 医生 `demo=false` 返回 `MODEL_UNAVAILABLE`、`citations=[]`；新增 `GuidelinePresetMvcTest.modelUnavailableAtApiReturnsNoAnswerOrCitations`：本机模型替身返回 503 时接口返回 `MODEL_UNAVAILABLE`、`answer=null`、`citations=[]`。 | `does not show an answer for MODEL_UNAVAILABLE`：不展示后端可能夹带的答案/引用。 | 通过。 |
| 引用错误 `INVALID_CITATION` | 新增 `GuidelinePresetMvcTest.fabricatedCitationAtApiReturnsInvalidCitationWithoutAnswerOrCitations`：模型返回存在但不在片段中的“伪造引用”，接口状态为 `INVALID_CITATION`、`answer=null`、`citations=[]`；服务层另有错误 fragment/version、非子串 quote、畸形/超大响应等拒绝测试。 | `does not show an answer for INVALID_CITATION`：不展示后端夹带内容，显示“引用校验未通过”。 | 通过。 |
| 外发关闭 | `GuidelinePresetMvcTest.defaultControllerWithoutOutboundEnvReturnsOutboundDisabledWithNullAnswerAndZeroNetwork`：默认环境 `OUTBOUND_DISABLED`、`answer=null`、`citations=[]`、模型调用 0。 | 预置 `OUTBOUND_DISABLED` 隐藏答案和引用。 | 通过。 |
| 请求失败、过期响应、重复提交 | — | `shows a request failure`、`ignores a stale response and prevents duplicate submissions`、预置畸形成功/失败恢复测试。 | 通过。 |
| 版本与停用生命周期 | `GuidelineMvcTest.newVersionReplacesActiveEvidence`、`duplicateImportIsRejectedAndRestartClearsMemory`；服务层停用/重启用竞态测试。 | 管理页启用/导入/停用测试。 | 通过（隔离测试）。 |

### 5.2 本轮实际执行的命令与结果

- 前端定向测试：`npm run test -- src/view/guideline.test.ts` → **19/19 passed**（含普通问答、预置问答、管理页）。
- 前端类型检查：`npm run type-check` → exit 0。
- 前端 lint：`npm run lint:check` → exit 0，0 errors（990 warnings，与本次改动无关的既有告警）。
- 后端预设 MVC 测试：`mvn -B -f guideline-mvc-test/pom.xml -Dtest=GuidelinePresetMvcTest test` → **7/7 passed**（含新增的 `INVALID_CITATION` 与 `MODEL_UNAVAILABLE` 接口级回归）。
- 后端评测：`GuidelineRetrievalEvaluationTest` 带三个 `-Dguideline.eval.*` 属性运行（含审查修订后的复跑）→ exit 0，结果见第 4 节；普通构建未带属性时跳过。
- 全量后端 Reactor：`mvn -B test`（在 `HRIP_Backend_match/`）→ BUILD SUCCESS（ruoyi-system 413 项，11 skipped，含未传评测属性而跳过的 `GuidelineRetrievalEvaluationTest`；0 failures / 0 errors）。
- 全量独立 MVC 模块：`mvn -B -f guideline-mvc-test/pom.xml test` → 20/20 passed（0 failures / 0 errors / 0 skipped），BUILD SUCCESS。
- 全量前端单测：`npm run test`（在 `ruoyi-web-vue3-ts/`）→ exit 0。

所有上述验证均为 MockMvc（测试身份注入）、jsdom 或进程内服务；没有经过生产 JWT 过滤器、真实角色缓存、真实浏览器登录或真实外部模型。前端现有 19 项测试只覆盖组件和 API mock，不是完整浏览器端到端验收。

## 6. 医生侧验收标准、审核人与审核记录（AC3）

### 6.1 拟定验收标准（待维护者与临床审核人确认）

1. **资料与题集**：审核对象必须是明确授权、版本固定且可追溯的规范（记录标题、来源、DOI/版本、哈希）；题集版本、参考依据页码和语料预处理脚本必须一起提供。未经授权或无法追溯版本的资料不进入验收。
2. **逐题依据核验**：对题集中每道有依据题，审核人确认检索到的片段属于预期版本/来源，引用原文支持所展示的回答，且不存在与指南相冲突或超出证据范围的临床主张。仅有字符串匹配、引用字段完整或演示答案，不算医学正确。
3. **拒答与边界**：对无依据题、个案、机构/项目事项和未授权信息，系统必须拒答或明确说明资料未提供依据，不得编造；拒答必须被审核人逐题确认，不能仅凭自动化状态判断。
4. **失败不展示无依据答案**：回答、引用缺失、模型不可用、引用校验失败等失败态不得展示未经验证的答案或引用；审核记录须包含这些状态的检查结果。
5. **通过结论**：只有审核人对约定题集逐题确认“证据正确、版本正确、回答临床可接受、拒答恰当”且无未解决的高风险分歧，才可记录为医生侧通过。是否采用具体准确率阈值（例如 95%）应由维护者/审核人在评测前书面约定；**目前未约定任何数值阈值，不得事后以单次结果或 0/24 宣称达标**。
6. **审核独立性**：审核人不能是回答生成或该决定的主要开发者；若存在商业或项目利益相关，应书面披露并由维护者决定是否需要第二人复核。

### 6.2 合适审核人要求与当前状态

- 应为具有相关临床专科资质的医师（本指南主题对应的脊柱外科/神经外科/骨科主治医师及以上），熟悉术中神经监测（IONM）或 GRADE/临床指南评价方法；如题集扩展到其他专科，需相应专科医师。
- 维护者应指定具体审核人并记录：姓名、职称、执业/专科背景、机构、利益冲突声明、指定日期、联系人确认方式。建议对争议题或高风险题安排第二位独立审核人。
- **当前状态：未指定、未确认。** 本文档不虚构任何人名或审核结论；在维护者确认审核人并完成审核前，医学验收状态一律为“未审核/未通过”。

### 6.3 审核记录（当前为空，待补）

| 字段 | 当前记录 |
|---|---|
| 审核人姓名/职称/机构 | 未指定 |
| 资质与利益冲突声明 | 未提供 |
| 指定日期 / 审核日期 | 未指定 / 未审核 |
| 审阅题集版本与语料哈希 | 拟审 Q01–Q30 / PDF SHA-256 同上；待审核人确认 |
| 逐题结论（正确依据、正确版本、答案可接受、拒答恰当） | 未提供 |
| 分歧与复核结论 | 未提供 |
| 最终结论（通过/有条件/不通过） | **未审核** |

建议维护者直接在后续记录中附上审核人对每题的结果（可复用 `guideline-153-evaluation-results.tsv` 的 `qid` 列）；没有这项记录，不能把 #153 或规格 #143 的医学验收标为通过。

## 7. 软件测试、医学有效性和临床适用性的区分（AC4）

| 维度 | 本轮结论 | 证据与限制 |
|---|---|---|
| 软件测试 | 列出的隔离接口/服务/前端测试通过 | 证明权限、状态机、引用字段校验、失败隐藏、版本/停用等程序行为；不证明医学正确或检索召回率达标。检索评测本身 0/24。 |
| 医学有效性 | **未评估、未通过** | 没有医生审核，没有人工逐题核对；生成的回答风险未评估。即使以后软件测试全过，字符串包含也不等于回答受证据支持。 |
| 临床适用性 | **未评估、未通过** | 没有真实临床工作流、真实患者、监管/地域适用性、长期使用或临床结局验证；当前页面仅演示原型，禁止用于临床决策。 |

## 8. 未覆盖场景与已知局限

- **检索维度**：中文问题对英文指南的跨语言检索、中文分词/同义词/改写/错别字/繁体、缩写与全称、数字与表格表达、多轮追问、长文档多段落命中排序均未覆盖。本次 0/24 正是跨语言字面检索缺口的结果。
- **语料与切分**：只使用单篇 11 页 PDF；每页一个 fragment（PDF 文本无空行），未覆盖真实段落级切分、扫描版 OCR、第三方图表/表格/图片内容、跨文档冲突、同时启用多版本或版本优先级。
- **真实模型**：未使用真实 Factory/密钥/外部模型，未评估真实生成回答、拒答语义、模型引用忠实度、超时/并发下的实际响应；当前项目边界仍禁止把真实指南发送外部模型，#152 的隔离/撤权仍未通过。
- **真实前端链路**：未在真实登录、JWT 过滤器、Redis 角色注销即时性和真实浏览器下验证；前端 19 项为 jsdom 组件测试。
- **语义评测**：没有检查回答主张是否被引用语义支持，也没有跨资料冲突处理、拒答题的语义覆盖或提示注入攻击集；这些是后续工作，不在本轮结果中冒充已验证。
- **性能**：未做 HTTP/模型端到端延迟或并发基准；当前时延仅为进程内单次微基准，不能用于承诺 SLA；性能阈值按 #143 未确定，因此不宣称性能通过。
- **其他阶段**：T9/T10 第二阶段（模拟病历问答、链上存证）未涉及。

## 9. 对原始 T 阶段标准的影响与本票状态

- **T4 规范检索能力**：原始锚点“对测试问题能检索到对应规范片段”在本轮官方 24 道有依据题上为 0/24，因此 **T4 不通过**；`NO_EVIDENCE` 文案、停用后不再返回旧片段等机制在隔离测试中成立，但不能抵消召回缺失。
- **T6 医生端问答页面**：前端和接口失败态、引用展示等隔离验证通过（见第 5 节），但未完成生产认证链与真实医生审核；不能宣称 T6 完整通过。
- **T8 测试、评测和演示**：本轮补充了真实环境/方法/题集/逐题结果的可审查记录，但检索 0 命中、无真实模型评测、无医生验收、无完整四场景演示视频；**T8 未完成**。
- 因此本报告只交付 #153 范围内的证据和真实状态，不能宣称 T4/T6/T8 或规格 #143 整体验收通过。

### 当前未完成事项（#153 保持 open）

1. **检索质量缺口**：为中文问题/英文指南提供可召回且可追溯的检索方案（并另行评审、评估授权边界），再重跑本评测；在此之前 0/24 是真实失败基线。
2. **真实模型回答评测**：需在满足外发/隔离边界的获授权环境中，对生成答案、语义支持、拒答、时延单独评测；不得用演示替身结果代替。
3. **医生侧审核**：由维护者确认符合第 6.2 节的审核人、确认验收标准/数值阈值，并完成第 6.3 节逐题审核记录。
4. **完整阶段验收**：T4/T6/T8 及规格 #143 仍按原流程核对，不以本报告代替。

## 10. 复现方式

1. 准备本地授权 PDF 的语料（输出必须在仓库外）：

```powershell
python scripts/guideline_153_prepare_corpus.py --pdf <本地授权PDF路径> --out <仓库外临时目录>\guideline153-corpus.txt
```

2. 在 `HRIP_Backend_match/` 下运行隔离评测（普通构建会跳过；需显式提供三个 `-Dguideline.eval.*` 属性，PowerShell 中用单引号保护属性参数）。代码强制 `corpus` 与 `out` 位于仓库外、`out` 不覆盖任何输入文件；`questions` 与 `truth` 是仓库内题集/关键词元数据。生成的 TSV 为 11 列（含 `question` 列；行尾分隔符随操作系统换行约定）：

```powershell
& '<maven.cmd>' -B -q -pl ruoyi-system '-Dtest=GuidelineRetrievalEvaluationTest' '-Dguideline.eval.corpus=<语料路径>' '-Dguideline.eval.questions=<仓库>/docs/guideline-source-evaluation-146.md' '-Dguideline.eval.truth=<仓库>/docs/guideline-153-evaluation-truth.tsv' '-Dguideline.eval.out=<仓库外临时目录>/guideline153-eval.tsv' test
```

3. 接口与前端验证：

```powershell
# HRIP_Backend_match/
& '<maven.cmd>' -B -f guideline-mvc-test\pom.xml '-Dtest=GuidelinePresetMvcTest' test
# ruoyi-web-vue3-ts/
npm run test -- src/view/guideline.test.ts
npm run type-check
npm run lint:check
```

4. 本次运行环境/时间：2027-01-02 Asia/Shanghai；该结果是一次观测，不是通过阈值；真实指南全文和临时语料不入库。
