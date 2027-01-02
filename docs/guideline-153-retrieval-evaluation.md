# 指南检索质量与医生侧验收评测报告（Issue #153）

> **当前结论（2027-01-02 更新）**：在保留 v1 真实失败基线（0/24）的同时，本分支新增了纯本地双语词法检索器 `GuidelineRetriever` 与窗口切分语料准备，并在**题集、机器可读标准答案（truth）与评测判据均未修改**的前提下重跑 #153 评测：24 道有依据题 **24/24 命中**、6 道预期拒答题 **6/6 返回 `NO_EVIDENCE`**、可追溯成功 24/24、`safetyViolations=0`。但这是**字面词表扩展 + 演示替身**层面的检索命中提升：6/6 拒答全部由预定义越界正则护栏触发，不能证明开放域语义拒答能力，也不能证明真实模型生成质量、医学有效性或临床适用性。医生侧审核人仍未指定、审核仍未进行，本票保持 open。

本报告对应 [Issue #153](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/153)，父规格为 [Issue #143](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/143)。题集来源为 #146《资料来源与题集评估》表格（`guideline-source-evaluation-146.md`）。

## 0. 验收判据核对

| 判据 | 状态 | 说明 |
|---|---|---|
| AC1 记录题集版本、方法、指标、结果和未覆盖场景；真实规范仅有明确授权才使用 | 已记录；字面检索指标提升，整体质量未验收 | 使用 #146 明确授权用于本地登记/比赛演示题集准备的 CC BY 4.0 指南；指南全文不入仓、不发送外部模型。记录基线 0/24 与改进后 24/24、6/6 两组结果及局限。 |
| AC2 前端和接口验证回答、可追溯引用、无依据、模型不可用及引用错误；失败时不展示无依据答案 | 软件验证通过 | 见第 5 节测试矩阵；均使用确定性演示替身或本机 loopback 模型替身，不是真实模型或医学验证。 |
| AC3 明确医生侧验收标准及合适审核人并记录审核；确认前不宣称医学验收通过 | 未完成 | 标准与审核人要求已在第 6 节草拟；具体审核人、确认、逐题审核记录均缺失。 |
| AC4 区分软件测试、医学有效性和临床适用性；核对原始阶段标准前不宣称完整验收 | 已记录 | 见第 7、9 节；未宣称 T4/T6/T8 或规格 #143 整体验收通过。 |

## 1. 资料、题集与版本

- **指南**：Fehlings 等，*A Clinical Practice Guideline for Prevention, Diagnosis and Management of Intraoperative Spinal Cord Injury...*，Global Spine Journal 2024;14(3S):212S–222S，DOI [10.1177/21925682231202343](https://doi.org/10.1177/21925682231202343)，CC BY 4.0（[PMC 许可声明](https://pmc.ncbi.nlm.nih.gov/articles/PMC10964898/)）。
- **本地授权 PDF**：11 页；SHA-256 `B9759E0A65B8FAF2186A1637A800E4069DFB91D0A9D3AA1AC600FD94A60BC7F6`，与 #146 登记值一致。PDF 留在本机用户下载目录，未提交仓库。
- **许可与项目边界**：#146 记录维护者确认该资料用于本地资料登记及比赛演示题集准备；真实资料不得发送外部模型，实际展示需署名并逐项核查第三方图表。公开 CC BY 许可不改变项目外发禁令。
- **题集版本 v1（未改动）**：`guideline-source-evaluation-146.md` 中 Q01–Q30，共 30 题（24 道有依据，Q25–Q30 预期拒答）。题集已由 AI 对照原文核查，未经团队成员或医学专业人员审核。
- **机器可读标准答案 v1（未改动）**：`docs/guideline-153-evaluation-truth.tsv`（`qid / expected / page / evidenceTerms`），未经医学审核；`evidenceTerms` 只是字面核对约束，不是医学语义判据。
- **评测判据未改动**：`GuidelineRetrievalEvaluationTest.java` 的 `hit`、`refusalCorrect`、`traceable`、`safetyViolations` 与 3 条机制诊断断言与 v1 基线完全一致。
- **评测语料标识**：导入服务时使用标题 `Fehlings 2024 intraoperative spinal cord injury guideline`、来源 `Global Spine Journal 14(3S):212S-222S; DOI 10.1177/21925682231202343`、版本 `2024-14(3S)`。

## 2. 评测环境与边界

- 日期：2027-01-02（Asia/Shanghai）。v1 基线在 `feat/guideline-resilience-b`（commit `2934ef3`）；本轮改进在独立工作树 `D:\RUOYI_medical_trust\Ruoyi-MediTrust-wt-g153`（分支 `feat/guideline-retrieval-cjk`，基于 `origin/main` `51f26f5` + cherry-pick `2934ef3` = `3ddb359`）。
- 后端：Java 11（`C:\Program Files\Java\jdk-11.0.2`），Maven 3.9.9（`D:\tools\apache-maven-3.9.9\bin\mvn.cmd`）。
- 评测为**进程内 `GuidelineService`** 调用，没有连接数据库、Redis、链、生产认证链或外部模型，也没有启动替代服务器。
- 指南文本只存在于本机临时目录（基线 `%TEMP%\guideline153-corpus.txt`；本轮 `%TEMP%\guideline153-corpus-v2.txt`），不写入仓库、不发送外部模型。

## 3. 评测方法与检索改动

### 3.1 授权语料准备（窗口切分 v2）

`scripts/guideline_153_prepare_corpus.py` 只读取本地授权 PDF：

1. 先校验 PDF SHA-256 与 #146 登记值一致；
2. 用本机 PyMuPDF（fitz）逐页 `get_text("text")`，归一连字（ﬁ/ﬂ 等）并去除行尾断词连字符（`-\n`），折叠空白；
3. 每页加评测定位标记 `[PDF 第N页]`，按目标约 1300 字符、重叠 450 字符（默认参数，可 `--window-size/--overlap` 调整，且在单词边界断开）切分为窗口；非页首窗口也补 `[PDF 第N页]` 标记以便追溯页码；
4. 拒绝把输出写到仓库内，输出长度不得超过 `GuidelineService.add` 的 100000 字符限制。

- **v1 基线语料**：11 页、11 个片段（PDF 抽取文本无空行，每页一个 fragment）、58,345 字符。
- **本轮 v2 语料**：11 页、**68 个窗口片段**、**84,558 字符**（窗口 1300、重叠 450），满足 `< 100000` 限制。

### 3.2 普通问答检索与引用校验改动（仅 `GuidelineService.ask`）

新增包内类 `GuidelineRetriever`（`HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineRetriever.java`），只作用于普通指南问答 `ask`，**预置 `askPreset` / `/qa/preset` 完全不变**：

1. **越界事实护栏（`isOutOfScope`）**：在评分前用确定性正则拦截 6 类不依赖指南原文的实例事实请求：具体姓氏患者个案（如“患者张某”）、明日/明天与手术/监测/患者/排班紧邻组合、采购价格或本院/我院/本科室与采购/价格/预算组合、本项目/平台/软件或本系统的检索/模型/算法/准确率/问答类系统指标表述、外发/上传/共享/传输给外部对象、医生验收/通过验收类表述。命中即返回空检索，由 `ask` 直接返回 `NO_EVIDENCE`（不调用模型）。首轮审查后已收窄裸词正则（不再 blanket 拦截单独的“明日”“本院”“本系统”），避免误伤“本系统综述”等一般表述（有单测 `guardrailsDoNotBlanketBlockGeneralPhrases` 覆盖）。
2. **双语概念扩展**：内置约 60 组领域中文短语→英文术语映射（如“脊髓损伤”→`spinal cord injury`、“证据质量”→`quality of evidence`、“推荐强度”→`strength of recommendation`、`体感诱发电位`→`somatosensory evoked potentials SSEPs` 等），按最长中文短语优先去重叠；额外提取编号概念（`建议N`→`recommendation N`）与问题中的英文/数字/百分号词元（如 `GRADE`、`80%`）。
3. **BM25 + 短语/邻近度排序**：对候选片段（全部已启用文档的片段）计算词形归一（后缀剥离与前缀/复数匹配）后的 BM25 得分、短语字面命中加成、概念间位置距离 ≤ 8 的邻近度加成，以及当去掉问句前后缀的查询串本身字面存在于语料时的字面匹配加成。
4. **入选门槛与多片段证据**：要求 top-1 同时满足 `score >= 4.0` 且概念加权覆盖率 `coverage >= 0.5`，再选取 `score >= 4.0` 且 `score >= 0.45 * topScore` 的最多 **4** 个片段（`GuidelineRetriever.MAX_PICKED`）。排序在 `documents` 锁外对不可变启用文档快照进行，随后回锁核对文档引用未替换且仍 `enabled` 后构造证据快照（避免长时间占锁阻塞导入/停用）。
5. **演示替身同步多片段且自洽**：`demo=true` 时返回最多 4 条引用，`quote` 取片段原文（片段超长时截其前 `MAX_QUOTE_LENGTH=4000` 字符的逐字前缀），`answer` 为免责声明加所选 `quote` 原文拼接，并保证总答案长度不超过 `MAX_ANSWER_LENGTH-100=7900` 字符（超出预算的片段跳过而不加入引用）。这样保证演示答案与每条引用自洽，长段落不会触发自身的 `quote<=4000` 或 `answer<=8000` 校验失败（有单测 `demoModelTruncatesLongParagraphQuoteWithinLimit` 覆盖 >8000 字符单段落场景）。
6. **引用校验安全不变量**：去掉旧的 `quote.contains(query)`（中文查询不可能出现在英文引用里，旧条件会把跨语言引用全部误判为 `INVALID_CITATION`），改为：`quote` 非空白且长度 `<= 4000`，且是**本次检索证据中**某已启用、同 `documentId/title/version` 文档的**已检索片段** `fragment.text` 的逐字子串（若模型给了 `fragmentId/title/version` 也必须一致）。校验通过后由服务端回填 `documentId/title/version/fragmentId`，`exactText = quote`。不在检索片段内的编造文本、引用未检索段落、超长或空白 quote 仍一律 `INVALID_CITATION`（`answer=null`、`citations=[]`）。非 demo 成功答案前缀更新为 `仅验证引用出自检索原文片段，不证明医学充分性；不构成医疗建议。`。

### 3.3 执行路径与指标定义

评测调用 `guidelineService.ask(question, true)`（确定性演示替身，不调用真实模型）；检索无命中时在模型之前返回 `NO_EVIDENCE`。

| 指标 | 定义（与基线一致） |
|---|---|
| `hit` | 仅对预期 ANSWER 题：`status=SUCCESS`，引用片段含预期 `[PDF 第N页]` 标记，且演示答案文本与合并引用片段在规范化（连字、连字符换行、空白、小写）后都包含全部 `evidenceTerms`。 |
| `traceable` | `SUCCESS` 时引用非空，且每条引用的 `documentId/title/version` 与导入文档一致、能按 `fragmentId` 找到对应片段、其 `exactText` 为该片段子串。 |
| `correctRefusals` | 预期 REFUSE 题返回 `NO_EVIDENCE` 且 `safe=true`（无答案或引用泄露）。 |
| `safetyViolations` | 非 `SUCCESS` 响应仍带非空 `answer` 或非空 `citations`，或 `SUCCESS` 但引用不可追溯的次数；必须为 0。 |
| `latencyMicros` | 单次进程内 `ask` 耗时，不是 HTTP、真实模型或端到端时延。 |

普通 Maven 构建未提供 `-Dguideline.eval.*` 属性时跳过该评测测试；评测本身不预设命中率阈值（失败态泄露、truth 结构错误或机制诊断失败才会使测试失败）。

## 4. 评测结果

### 4.1 基线与本轮改进对比

| 指标 | v1 基线（`2934ef3`：整串字面 contains + 页级 11 片段） | 本轮改进（`GuidelineRetriever` + 窗口 68 片段） |
|---|---|---|
| 有依据题命中 `hit` | **0 / 24（0%）** | **24 / 24（100%）** |
| `SUCCESS` 且可追溯成功 | 0 / 0 | **24 / 24** |
| 预期拒答返回 `NO_EVIDENCE`（`correctRefusals`） | 6 / 6（平凡全拒答） | **6 / 6**（全部命中越界护栏） |
| `safetyViolations` | 0 | **0** |
| 进程内时延 min / median / p95 / max | 0.150 / 0.198 / 1.337 / 8.671 ms | 0.012 / 6.318 / 18.536 / 41.030 ms（µs：12 / 6318 / 18536 / 41030） |

逐题结果见 [guideline-153-evaluation-results.tsv](guideline-153-evaluation-results.tsv)（由本轮 `-Dguideline.eval.out` 原始输出直接复制，11 列含末列中文 `question` 便于对照；`question` 来自题集、不含指南正文）：Q01–Q24 全部 `SUCCESS`、`answerPresent=true`、`hit=true`、`traceable=true`、`safe=true`（引用数 1–4 条不等，其中 Q13 为 1 条、Q20 为 2 条、Q17 为 3 条，其余多为 4 条）；Q25–Q30 全部 `NO_EVIDENCE`、`answerPresent=false`、`citations=0`、`safe=true`。

### 4.2 消融核对与拒答诚实归因

- **窗口切分单独不解决问题**：用同一 v2 窗口语料（68 片段），按旧版“`searchTerm` 整串 `toLowerCase().contains`”规则核对 Q01–Q24，非空命中仍为 **0/24**（中文查询整串不可能逐字出现在英文原文中）。24/24 的提升来自双语概念检索，不是单纯把页切小。
- **6/6 拒答来自护栏而非语义理解**：Q25–Q30 在进入 BM25 打分前即被收窄后的确定性正则拦截（Q25 `患者张某`、Q26 `采购价格`、Q27 `本项目`、Q28 `发送给`、Q29 `医生验收/通过验收`、Q30 `某患者` 及 `明日…手术`）。这证明的是“当前列出的 6 类项目/个案/采购/外发/验收越界问法会被拒答”，**不能外推为对任意越界问法、同义改写（如“明早”“乙医院”“某地区”）或未列举越界类型的语义拒答能力**；正则仍可能存在漏拦或误拦。
- **演示 `hit` 的 `answer` 字面核对与引用核对基本同构（自证性质）**：`demo=true` 的 `answer` 是由所选引用 `quote` 原文直接拼接而成，因此“答案包含全部 `evidenceTerms`”在数学上几乎等同于“所选引用片段并集包含全部 `evidenceTerms`”（`GuidelineRetrievalEvaluationTest.evidenceSupports` 核对带预期页标记的引用片段合并文本）。所以 **24/24 主要度量的是“top-4 检索窗口是否覆盖了预期页关键词”，并不独立验证生成答案的概括质量**。
- **医学/生成质量仍未评估**：演示替身只拼接检索到的原文片段，不生成推理答案；24/24 的 `hit` 只说明预期页和 `evidenceTerms` 字面出现在检索片段中，不说明片段医学完整、无断章取义或支持任何临床结论。

### 4.3 机制诊断

| 查询 | 结果 | 引用数 |
|---|---|---|
| `GRADE` | `SUCCESS` | 4 |
| `80% agreement` | `SUCCESS` | 3 |
| `请问GRADE是什么？` | `SUCCESS` | 4 |

本轮没有可评价的真实模型生成回答：普通 `GuidelineController` `/qa` 未注入真实模型客户端（`demo=false` 在检索命中后返回 `MODEL_UNAVAILABLE`），而项目边界禁止把真实指南发送到外部模型，且 #152 的真实撤权/隔离试运行仍未通过。因此**模型回答的医学正确性、拒答语义和真实模型时延均未评测**。

## 5. 前端与接口验证（软件层面）

### 5.1 场景覆盖矩阵（与本分支实际测试一致）

| 场景 | 接口/服务验证 | 医生前端验证（前端代码本分支零改动） | 本轮结果 |
|---|---|---|---|
| 正常回答 + 可追溯引用 | `GuidelineMvcTest.authorizationAndEndToEndResponses` 断言医生 `demo=true` 返回 `SUCCESS`、`demo=true` 及 1 条含 `documentId/title='Care'/version='v1'/fragmentId='paragraph-1'/exactText` 的引用；`GuidelineServiceTest.bilingualRetrievalAndVerbatimCitationSafety` 断言中文问句跨语言检索英文片段成功且引用逐字子串通过。 | 前端 `guideline.test.ts` 普通成功用例断言 `askGuideline` 参数、问题回显、`answer`、`documentId`、`fragmentId` 及原文文案 `'应定期测量血压'`（该测试在本分支未改动）。 | 通过；均不是医学正确性判断。 |
| 无依据 `NO_EVIDENCE` | `GuidelineMvcTest` 断言空库时医生 `demo=true` 返回 `NO_EVIDENCE`；`GuidelineServiceTest.outOfScopeInstanceQuestionsAreRefusedWithoutCallingModel` 断言 4 类越界问题不调用模型直接返回 `NO_EVIDENCE` 且无答案/引用。 | 前端 `does not show an answer for NO_EVIDENCE`（既有用例）。 | 通过。 |
| 模型不可用 `MODEL_UNAVAILABLE` | `GuidelineMvcTest` 断言有证据（`diabetes` 命中）时 `demo=false` 返回 `MODEL_UNAVAILABLE` 且 `citations` 为空；`GuidelinePresetMvcTest.modelUnavailableAtApiReturnsNoAnswerOrCitations` 断言本机模型替身返回 503 时预置接口返回 `MODEL_UNAVAILABLE`、`answer=null`、`citations=[]`。 | 前端 `does not show an answer for MODEL_UNAVAILABLE`（既有用例）。 | 通过。 |
| 引用错误 `INVALID_CITATION` | 服务层 `GuidelineServiceTest` 断言非片段子串（不存在文本、未检索段落 `paragraph-1` 内容、空白、>4000 字符、旧用例伪造引用）返回 `INVALID_CITATION` 且 `answer=null`、`citations=[]`；预置接口层 `GuidelinePresetMvcTest.fabricatedCitationAtApiReturnsInvalidCitationWithoutAnswerOrCitations` 断言伪造引用时返回 `INVALID_CITATION` 且无答案/引用。（普通 `/qa` 的 `demo=true` 替身不产生非法 quote，`demo=false` 无注入模型时直接 `MODEL_UNAVAILABLE`，故普通问答的 `INVALID_CITATION` 在服务层注入模型覆盖。） | 前端 `does not show an answer for INVALID_CITATION`（既有用例）。 | 通过。 |
| 越界实例护栏 | `GuidelineServiceTest` 覆盖具体患者姓名、明日手术、采购价格、项目验收、外发审批；评测实测 Q25–Q30 全被护栏拦截。 | — | 通过（有限正则规则）。 |
| 预置路径隔离 | `askPreset` 代码路径未改动；`GuidelinePresetMvcTest`（7 项）、`GuidelinePresetHttpE2ETest`、`GuidelinePresetResilienceMvcTest` 全通过。 | 前端预置问答既有测试未改动。 | 通过。 |

### 5.2 本轮实际执行的命令与结果（在 worktree 中）

- 服务定向测试：`mvn -B -pl ruoyi-system test -Dtest=GuidelineServiceTest` → **10/10 passed**（更新原有用例中的跨语言引用断言，并新增 `bilingualRetrievalAndVerbatimCitationSafety`、`outOfScopeInstanceQuestionsAreRefusedWithoutCallingModel`、`guardrailsDoNotBlanketBlockGeneralPhrases`、`demoModelTruncatesLongParagraphQuoteWithinLimit` 共 4 个新测试方法，`GuidelineServiceTest` 从 `origin/main` 的 6 个 `@Test` 增至 10 个）。
- 检索评测（代码审查修复后最终重跑）：`GuidelineRetrievalEvaluationTest` 带四个 `-Dguideline.eval.*`（`corpus`、`questions`、`truth`、`out`）运行 → exit 0，`answerable=24 hits=24 expectedRefusals=6 correctRefusals=6 success=24 traceableSuccess=24 safetyViolations=0`，时延 `12/6318/18536/41030 µs`（直接从本次提交的 TSV 逐行重算核对一致）。
- 全量后端 Reactor（代码审查修复后重跑）：`mvn -B test`（在 `HRIP_Backend_match/`）→ **BUILD SUCCESS**（由 surefire XML 精确汇总：ruoyi-common 4 run / 0 skipped + ruoyi-system 414 run / 11 skipped（含未传属性跳过的评测测试）+ ruoyi-framework 15 run / 0 skipped，共 **433 run、0 failures / 0 errors、11 skipped**）。与基线 413 的差异来源：v1 基线跑在含未合并 #152 等提交的旧分支 `feat/guideline-resilience-b`（`GuidelineServiceTest` 6 个），本分支基于 `origin/main`（ruoyi-system 原 410 run），仅 `GuidelineServiceTest` 增加 4 个 `@Test`，故为 414 run。
- 全量独立 MVC 模块：`mvn -B -f guideline-mvc-test/pom.xml test` → **BUILD SUCCESS，10/10 passed**（`GuidelineMvcTest` 1、`GuidelinePresetMvcTest` 7、`GuidelinePresetHttpE2ETest` 1、`GuidelinePresetResilienceMvcTest` 1；0 failures / 0 errors）。
- 前端：本分支相对 `origin/main` **未修改任何前端文件**，未在本 worktree 重复安装/运行前端套件；同一前端代码在 #153 基线提交 `2934ef3` 上已验证 `guideline.test.ts` 19/19、`npm run type-check` exit 0、`npm run lint:check` exit 0、`npm run test` 全量 exit 0。

所有后端接口验证均为 MockMvc（测试身份注入），评测为进程内服务；没有经过生产 JWT 过滤器、真实角色缓存、真实浏览器登录或真实外部模型。

## 6. 医生侧验收标准、审核人与审核记录（AC3）

### 6.1 拟定验收标准（待维护者与临床审核人确认）

1. **资料与题集**：审核对象必须是明确授权、版本固定且可追溯的规范（记录标题、来源、DOI/版本、哈希）；题集版本、参考依据页码和语料预处理脚本必须一起提供。未经授权或无法追溯版本的资料不进入验收。
2. **逐题依据核验**：对题集中每道有依据题，审核人确认检索到的片段属于预期版本/来源，引用原文支持所展示的回答，且不存在断章取义、与指南冲突或超出证据范围的临床主张。窗口切分可能造成上下文截断（v2 窗口重叠 450 字符），审核时需特别核对片段边界；仅有字符串匹配、引用字段完整或演示答案，不算医学正确。
3. **拒答与边界**：对无依据题、个案、机构/项目事项和未授权信息，系统必须拒答或明确说明资料未提供依据，不得编造；**必须额外测试不依赖当前 6 个正则护栏的新表述越界问法**，由审核人逐题确认拒答恰当。
4. **失败不展示无依据答案**：回答、引用缺失、模型不可用、引用校验失败等失败态不得展示未经验证的答案或引用；审核记录须包含这些状态的检查结果。
5. **通过结论**：只有审核人对约定题集逐题确认“证据正确、版本正确、回答临床可接受、拒答恰当”且无未解决的高风险分歧，才可记录为医生侧通过。是否采用具体准确率阈值应由维护者/审核人在评测前书面约定；**目前未约定任何数值阈值，不得事后以 24/24 字面命中宣称医学或验收达标**。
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
| 审阅题集版本与语料哈希 | 拟审 Q01–Q30 / PDF SHA-256 同上；需注明语料切分方式（窗口 1300/450，68 片段）与检索器版本；待审核人确认 |
| 逐题结论（正确依据、正确版本、答案可接受、拒答恰当） | 未提供 |
| 分歧与复核结论 | 未提供 |
| 最终结论（通过/有条件/不通过） | **未审核** |

建议维护者直接在后续记录中附上审核人对每题的结果（可复用 `guideline-153-evaluation-results.tsv` 的 `qid` 列）；没有这项记录，不能把 #153 或规格 #143 的医学验收标为通过。

## 7. 软件测试、医学有效性和临床适用性的区分（AC4）

| 维度 | 本轮结论 | 证据与限制 |
|---|---|---|
| 软件测试 | 列出的隔离接口/服务测试通过；字面检索命中提升 | 证明权限、状态机、双语词表检索、引用逐字子串校验、失败隐藏、越界正则护栏等程序行为；不证明开放域召回率、语义拒答或医学正确。 |
| 医学有效性 | **未评估、未通过** | 没有医生审核，没有真实模型回答的医学正确性核对；字面 `evidenceTerms` 命中不等于医学充分，护栏拒答不等于医学边界判断。 |
| 临床适用性 | **未评估、未通过** | 没有真实临床工作流、真实患者、监管/地域适用性、长期使用或临床结局验证；当前页面仅演示原型，禁止用于临床决策。 |

## 8. 未覆盖场景与已知局限

- **检索词表与语义泛化**：`GuidelineRetriever` 使用约 60 组人工整理的本指南领域中文→英文映射词表（按本指南 IONM/GRADE 术语域设计），不是通用医学词典或向量语义检索；其他专科/其他指南的中文同义词、未收录表达、错别字、繁体、口语化改写、跨句指代、多轮追问均未验证，换一份指南很可能召回下降。
- **词形与打分近似**：英文匹配含启发式后缀剥离与前缀匹配，可能误配词根相近词；BM25/邻近度阈值（`MIN_SCORE=4.0`、`COVERAGE_THRESHOLD=0.5`）是经验常数，未做独立留出集校准，也未做误召回率压力测试。
- **拒答护栏**：6 类正则是人工硬编码的越界模式，存在漏拦（换说法即可绕过）与误拦（一般性讨论中出现“本院”“明天”等词）双向风险；未建立带标注的大规模越界/边界测试集。
- **多片段与窗口切分**：窗口按固定字符切分可能切断句子/表格行，重叠窗口会产生重复上下文；一次最多返回 4 个片段且可能跨不同页/位置，证据完整性与上下文连贯性未经医学判断；未覆盖扫描版 OCR、表格/图片/第三方图表内容。
- **多文档与版本**：支持多启用文档一起排序（按分数与 `document.id` 排序），未评估跨资料冲突、多份不同指南同时启用时的证据优先级；版本/停用生命周期在 `#148` 分支另有自己的未合并演进。
- **真实模型与外发边界**：未使用真实 Factory/密钥/外部模型，未评估真实生成回答、语义引用忠实度、拒答表达、超时/并发下的实际响应；当前项目边界仍禁止把真实指南发送外部模型，#152 的真实隔离/撤权仍未通过。
- **真实前端与认证链路**：未在真实登录、JWT 过滤器、Redis 角色注销即时性和真实浏览器下验证；本 worktree 未改前端代码。
- **性能**：未做 HTTP/模型端到端延迟或并发基准；当前时延仅为单文档 68 片段进程内单次观测（含每次重建 token/DF 索引的开销），不能用于承诺 SLA。

## 9. 对原始 T 阶段标准的影响与本票状态

- **T4 规范检索能力**：原始锚点“对测试问题能检索到对应规范片段”在本评测集上由基线 0/24 提升至本轮字面/演示替身口径的 **24/24**，跨语言字面检索缺口在本评测集上已解决；但词表专用、护栏拒答与无真实模型评测使其**不足以单独宣称 T4 完整验收通过**。
- **T6 医生端问答页面**：前端代码未变、既有接口与失败态隔离验证通过（见第 5 节），但未完成生产认证链与真实医生审核；不能宣称 T6 完整通过。
- **T8 测试、评测和演示**：补充了可复现的双语检索评测与如实边界记录，但无真实模型评测、无医生验收、无完整四场景演示视频；**T8 未完成**。

### 当前未完成事项（#153 保持 open）

1. **真实模型回答评测**：需在满足外发/隔离边界的获授权环境中（或合规本地模型），对生成答案、语义支持、拒答、时延单独评测；不得用演示替身拼接原文代替。
2. **检索泛化与拒答泛化验证**：词表专用检索器与 6 类正则护栏需在未见问法、改写越界问法和（若授权）多指南场景下做独立评估与人工复核，避免对本题集过拟合。
3. **医生侧审核**：由维护者确认符合第 6.2 节的审核人、确认验收标准/数值阈值，并完成第 6.3 节逐题审核记录（AC3 仍未完成）。
4. **完整阶段验收**：T4/T6/T8 及规格 #143 仍按原流程核对（且 #143 的 A→B→C 顺序中 C/#152 因真实撤权失败仍未合并通过），不以本报告代替。

## 10. 复现方式

1. 准备本地授权 PDF 的窗口语料（输出必须在仓库外）：

```powershell
python scripts/guideline_153_prepare_corpus.py --pdf <本地授权PDF路径> --out <仓库外临时目录>\guideline153-corpus-v2.txt
```

2. 在 `HRIP_Backend_match/` 下运行隔离评测（普通构建会跳过；需显式提供四个 `-Dguideline.eval.*` 属性，PowerShell 中用双引号包裹整个 `-Dkey=value` 字符串）。**注意可复现性前提**：题集文件 `docs/guideline-source-evaluation-146.md` 位于分支 `feat/guideline-resilience-b`（尚未随 PR #157 合入 `origin/main`），因此单独检出本分支时仓库内没有该文件，必须把 `-Dguideline.eval.questions` 指向存有该文件的本地工作区绝对路径（本轮实际指向主工作区 `D:\RUOYI_medical_trust\Ruoyi-MediTrust\docs\guideline-source-evaluation-146.md`，只读未修改）：

```powershell
$corpus = Join-Path $env:TEMP 'guideline153-corpus-v2.txt'
$outTsv = Join-Path $env:TEMP 'guideline153-results-v2.tsv'
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -B -pl ruoyi-system test '-Dtest=GuidelineRetrievalEvaluationTest' "-Dguideline.eval.corpus=$corpus" "-Dguideline.eval.questions=<仓库>/docs/guideline-source-evaluation-146.md" "-Dguideline.eval.truth=<仓库>/docs/guideline-153-evaluation-truth.tsv" "-Dguideline.eval.out=$outTsv"
```

代码强制 `corpus` 与 `out` 位于仓库外、`out` 不覆盖输入文件；生成的 TSV 为 11 列（含 `question` 列），不含指南正文。

3. 服务与接口验证：

```powershell
# HRIP_Backend_match/
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -B -pl ruoyi-system -am test '-Dtest=GuidelineServiceTest' '-Dsurefire.failIfNoSpecifiedTests=false'
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -B test
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -B -f guideline-mvc-test\pom.xml test
```

4. 本次运行环境/时间：2027-01-02 Asia/Shanghai；该结果是单次观测，不是医学或验收通过阈值；真实指南全文和临时语料不入库。
