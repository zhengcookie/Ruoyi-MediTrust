# 指南检索质量与医生侧验收评测报告（Issue #153）

> **当前结论（2027-01-02 合并收口更新，分支 `ticket/153-retrieval-closeout`）**：本分支已把 `feat/guideline-retrieval-cjk`（`6a334c1`）合并进含 #145 隔离基线与 #148 版本生命周期的集成基线 `0e974ec`（祖先 `b26a9d0` 已含 C/#152），合并提交为 `1db1467`。在**题集、`docs/guideline-153-evaluation-truth.tsv` 与 `GuidelineRetrievalEvaluationTest` 判据均未修改**的前提下实测：Q01–Q24 **24/24 命中**且 `traceable` 24/24、`safe` 30/30、`safetyViolations=0`，Q25–Q30 **6/6 返回 NO_EVIDENCE**。
>
> **维护者 AC3 决定（2027-01-02）**：维护者（maintainer，用户本人）选定选项 **按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）**；**仅就比赛阶段**而言，§6.1 六项审核标准 + 维护者确认的 AI 对照原文交叉核对 + 软件评测记录被接受为比赛阶段审核记录，替代临床医生人工审核记录（详见 §6.2、§6.3）。
>
> **醒目边界声明（表头/全局必须同时阅读）**：
> 1. **本次未进行临床医生人工审核**（§6.3 逐题人工临床审核状态全部为「未执行」，不虚构任何医师姓名、机构、职称、签名或临床审核日期）。
> 2. **不宣称医学有效性或临床适用性验收通过**：上述豁免只替代比赛阶段收口所需的审核记录形式，不等于临床有效性、临床适用性或医学安全已获验证。
> 3. **不宣称 T4/T6/T8 完整通过**（也不宣称规格 #143 整体验收通过）。
> 4. **未在普通问答 /qa 完成真实模型问答评测**：本评测中 demo=true 的答案只是把检索到的原文引用拼接在固定免责声明之后（按长度预算最多 4 条），并非真实模型生成的医学回答；Q25–Q30 的 6/6 拒答全部由 BM25 打分之前的**预定义正则护栏**触发，不是开放域语义拒答。

本报告对应 [Issue #153](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/153)，父规格为 [Issue #143](https://github.com/zhengcookie/Ruoyi-MediTrust/issues/143)。题集来源为 #146《资料来源与题集评估》表格（`docs/guideline-source-evaluation-146.md`）。

## 0. 验收判据核对

| 判据 | 状态 | 说明 |
|---|---|---|
| AC1 记录题集版本、方法、指标、结果和未覆盖场景；真实规范仅有明确授权才使用 | 已记录；字面检索指标提升，医学/临床质量未验收 | 使用 #146 明确授权用于本地登记/比赛演示题集准备的 CC BY 4.0 指南；指南全文不入仓、不发送外部模型。记录基线 0/24、6a334c1 测量 24/24 与本次合并分支实测 24/24、6/6 及各自局限。 |
| AC2 前端和接口验证回答、可追溯引用、无依据、模型不可用及引用错误；失败时不展示无依据答案 | 集成收口与评审修复后后端软件验证、前端全量验证均通过（前端由主代理在集成收口 tip `93e4bac` 实测 11 文件/74 测试全过，见 §5.2） | 见第 5 节测试矩阵；均使用确定性演示替身或离线测试替身，不是真实模型或医学验证。引用校验已收紧为 `fragmentId` 必须非空（§3.2 第 7 条）。 |
| AC3 明确医生侧验收标准及合适审核人并记录审核；未确认前不宣称医学验收通过 | 比赛阶段审核替代方案已由维护者决定并记录；临床医生人工审核未执行 | §6.2、§6.3 已记录维护者于 2027-01-02 的决定：按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）。仅比赛阶段以 §6.1 六项标准 + 维护者确认的 AI 原文交叉核对 + 软件评测记录作为比赛阶段审核记录；不再仅以「审核人未指定」将比赛范围 AC3 记录标为未完成，但**未进行临床医生人工审核，不据此宣称医学验收通过**。 |
| AC4 区分软件测试、医学有效性和临床适用性；核对原始阶段标准前不宣称完整验收 | 已记录 | 见第 7、9 节；不宣称医学有效性/临床适用性验收通过，不宣称 T4/T6/T8 或规格 #143 整体验收通过。 |

## 1. 资料、题集与版本

- **指南**：Fehlings 等，*A Clinical Practice Guideline for Prevention, Diagnosis and Management of Intraoperative Spinal Cord Injury...*，Global Spine Journal 2024;14(3S):212S–222S，DOI [10.1177/21925682231202343](https://doi.org/10.1177/21925682231202343)，CC BY 4.0（[PMC 许可声明](https://pmc.ncbi.nlm.nih.gov/articles/PMC10964898/)）。
- **本地授权 PDF**：11 页；SHA-256 `B9759E0A65B8FAF2186A1637A800E4069DFB91D0A9D3AA1AC600FD94A60BC7F6`，与 #146 登记值一致。PDF 留在本机用户下载目录，未提交仓库。
- **许可与项目边界**：#146 记录维护者确认该资料用于本地资料登记及比赛演示题集准备；真实资料不得发送外部模型，实际展示需署名并逐项核查第三方图表。公开 CC BY 许可不改变项目外发禁令。
- **题集版本 v1（未改动）**：`docs/guideline-source-evaluation-146.md` 中 Q01–Q30，共 30 题（24 道有依据，Q25–Q30 预期拒答），该文件在本合并分支基线内。题集已由 AI 对照原文交叉核查，未经团队成员或临床医生医学审核；维护者于 2027-01-02 在 #146 接受现有 AI 核对作为比赛范围收口条件（#146 先例，见 §6.2）。
- **机器可读标准答案 v1（未改动）**：`docs/guideline-153-evaluation-truth.tsv`（`qid / expected / page / evidenceTerms`），未经医学审核；`evidenceTerms` 只是字面核对约束，不是医学语义判据。本次合并分支重跑前后该文件与仓库基线逐字节一致（未修改）。
- **评测判据未改动**：`GuidelineRetrievalEvaluationTest.java` 的 `hit`、`refusalCorrect`、`traceable`、`safetyViolations` 与 3 条机制诊断断言与基线一致；未修改任何 pass/hit/refusal 判据。
- **评测语料标识**：导入服务时使用标题 `Fehlings 2024 intraoperative spinal cord injury guideline`、来源 `Global Spine Journal 14(3S):212S-222S; DOI 10.1177/21925682231202343`、版本 `2024-14(3S)`。

## 2. 评测环境与边界

- 日期：2027-01-02（Asia/Shanghai）。
  - v1 基线：分支 `feat/guideline-resilience-b`（commit `2934ef3`）；
  - 先前 6a334c1 改进测量：分支 `feat/guideline-retrieval-cjk`（tip `6a334c1`，基于 `origin/main` `51f26f5` + `2934ef3`）；
  - 本次合并收口：worktree `D:/RUOYI_medical_trust/wt-153`，分支 `ticket/153-retrieval-closeout`，基于集成基线 `0e974ec`（祖先 `b26a9d0` 已含 C/#152；基线同时含 #145 隔离基线与 #148 版本生命周期）合并 `6a334c1`，merge commit `1db1467`；Maven 离线 `-o` 测试。
- 后端：Java 11（JDK 11.0.2），Maven 3.9.9（`D:/tools/apache-maven-3.9.9/bin/mvn.cmd`）。
- 评测为**进程内 `GuidelineService`** 调用，MockMvc 为离线隔离测试；本次 closeout **没有连接或修改数据库、Redis、区块链、证书或外部模型**，也没有启动替代服务器。
- 指南文本只存在于本机临时目录（基线 %TEMP%/guideline153-corpus.txt；v2 窗口语料 `C:/Users/ZHENG/AppData/Local/Temp/guideline153-corpus-v2.txt`），不写入仓库、不发送外部模型。

## 3. 评测方法与检索改动

### 3.1 授权语料准备（窗口切分 v2）

`scripts/guideline_153_prepare_corpus.py` 只读取本地授权 PDF：

1. 先校验 PDF SHA-256 与 #146 登记值一致；
2. 用本机 PyMuPDF（fitz）逐页 `get_text("text")`，归一连字（ﬁ/ﬂ 等）并去除行尾断词连字符，折叠空白；
3. 每页加评测定位标记 `[PDF 第N页]`，按目标约 1300 字符、重叠 450 字符（默认参数，可用 `--window-size`/`--overlap` 调整，且在单词边界断开）切分为窗口；非页首窗口也补 `[PDF 第N页]` 标记以便追溯页码；
4. 拒绝把输出写到仓库内，输出长度不得超过 `GuidelineService.add` 的 100000 字符限制。

- **v1 基线语料**：11 页、11 个片段（PDF 抽取文本无空行，每页一个 fragment）、58,345 字符。
- **本轮 v2 语料**：11 页、**68 个窗口片段**、**84,558 字符**（窗口 1300、重叠 450），满足 **< 100000** 限制。窗口切分发生在**离线语料准备脚本**里：脚本把窗口用空行连接，导入 `GuidelineService.add()` 后按空行切分为 68 个 `Document.fragments`（ID 为 `paragraph-1..N`）。`GuidelineRetriever` **直接在 `Document.fragments` 上打分，不在服务内二次切分**——因此手工导入自然分段文本时仍保留 #148 的按空行切分与连续 `paragraph-N` 编号预期（`chunksOnlyOnBlankLinesAndNumbersKeptFragmentsContiguously` 通过）。

### 3.2 普通问答检索与引用校验改动（仅 GuidelineService.ask，askPreset 不变）

新增类 `GuidelineRetriever`（`HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/guideline/GuidelineRetriever.java`），只作用于普通指南问答 `ask`，**预置 `askPreset` / `/qa/preset` 路径契约完全不变**：

1. **越界事实护栏**：在 BM25 评分前用确定性正则拦截 6 类不依赖指南原文的实例事实请求：具体姓氏患者个案（如“患者张某”）、明日/明天与手术/监测/患者/排班紧邻组合、采购价格或本院/我院/本科室与采购/价格/预算组合、本项目/平台/软件或本系统的检索/模型/算法/准确率/问答类系统指标表述、外发/上传/共享/传输给外部对象、医生验收/通过验收类表述。命中即返回空检索，由普通问答 `ask`（非预置 `/qa`）在检索/模型之前直接返回 `NO_EVIDENCE`（**不进入 BM25 打分、不调用模型**）。这些正则护栏仅作用于一般非预置 `/qa`；预置 `/qa/preset`（`askPreset`）**不经过**这些护栏，也不改变其契约。首轮审查后已收窄裸词正则，避免误伤“本系统综述”等一般表述（单测 `guardrailsDoNotBlanketBlockGeneralPhrases` 覆盖）。
2. **双语概念扩展**：内置约 60 组领域中文短语→英文术语映射，按最长中文短语优先去重叠；额外提取编号概念（建议N→recommendation N）与问题中的英文/数字/百分号词元（如 GRADE、80%）。`GuidelineRetriever` 在检索时对中文问题做术语扩展。
3. **BM25 + 短语/邻近度排序**：对候选片段（已启用文档的 `Document.fragments`）计算词形归一后的 BM25 得分、短语字面命中加成、概念间位置距离邻近度加成（PROXIMITY_BONUS=4.0），以及概念权重（百分数/带小数点 token 权重 4.0、短 ASCII 术语 3.0、其他概念 2.5）。
4. **入选门槛与多片段证据**：要求 top-1 同时满足 `score >= 4.0`（MIN_SCORE）且概念加权覆盖率 `coverage >= 0.5`（COVERAGE_THRESHOLD），再选取 `score >= 4.0` 且 `score >= 0.45 * topScore`（RELATIVE_SCORE_RATIO）的最多 **4** 个片段（`MAX_PICKED=4`）。
5. **多片段与 #148 版本/revision 快照并发兼容**：`GuidelineService.ask` 在 `synchronized (documents)` 中先快照启用文档列表与 `documentRevisions`，在锁外执行 `GuidelineRetriever.rank(question, enabled)`，再回锁按文档归并入选片段，并核对文档实例未替换、`current.enabled` 仍为 true 且当前 revision 等于快照 revision 后构造证据 `new Document(matched, selectedFragments)`（保留原 `paragraph-N` 片段 ID）。#148 的按空行切分 `paragraph-N`、trim 后 title+source 大小写敏感分组、版本串精确匹配、重复版本（含已停用版本）在任何状态变更前原子拒绝、`add`/`enable` 互斥停用同组兄弟、`disable` 停用目标、停用文档仍占 100 容量上限均保持原实现。
6. **演示替身同步多片段且自洽**：`demo=true` 时返回最多 4 条引用，`quote` 取片段原文（片段超过 4000 字符时截前 `MAX_QUOTE_LENGTH=4000` 字符的逐字前缀），`answer` 为免责声明加所选 `quote` 原文拼接；若加入某片段会使总答案长度超过 `MAX_ANSWER_LENGTH-100=7900`（`MAX_ANSWER_LENGTH=8000`）则跳过该片段，保证总答案不超过长度预算（单测 `demoModelTruncatesLongParagraphQuoteWithinLimit` 覆盖 >8000 字符长段落场景）。
7. **引用校验安全不变量（结合 #153 逐字子串与 #148 锁内 enabled+revision 复核）**：去掉旧的 `quote.contains(query)`，改为：模型返回 `SUCCESS` 后，在**持有 `documents` 锁的同一个临界区**内，先核对全部入选证据文档当前仍存在、`enabled=true` 且当前 `documentRevisions` 等于检索后快照 revision（不满足即整体返回 `INVALID_CITATION`）；再逐条核对引用：`quote` 非空白且长度 1..4000、`citation.fragmentId` **必须非空**（普通非预置 `ask` 已移除 null 通配；预置 `askPreset` 同样要求非空）、引用 `documentId` 对应本轮入选证据文档且当前文档 `version`/`title` 与该证据一致（`citation.title`/`citation.version` 非空时也须一致，不会允许跨文档/跨版本冒用）、当前 revision 仍未变（`isCurrentUnchanged` 辅助方法统一核对 `current != null && current.enabled && revision 未变`），且 `quote` 必须是本轮入选证据中 **`fragment.id == citation.fragmentId` 的那个精确片段** `fragment.text` 的**逐字子串**（不再回退到“首个包含该 quote 的片段”，也不匹配同文档其他未检索或不同片段），通过后回填为 5 字段 `Citation(documentId, title, version, fragmentId, exactText=quote)`。`fragmentId` 为 null（即使 quote 恰好出现在检索片段里）、指向未检索/错误片段、跨文档/跨版本冒用、编造文本、超长或空白 quote、迟到答案遇到停用/重新启用/新版本切换导致 revision 变化，一律 `INVALID_CITATION`（`answer=null`、`citations=[]`）。非 demo 成功答案前缀为：仅验证引用出自检索原文片段，不证明医学充分性；不构成医疗建议。

### 3.3 执行路径与指标定义

评测调用 `guidelineService.ask(question, model, true)`（确定性演示替身，不调用真实模型）；检索无命中时在模型之前返回 `NO_EVIDENCE`。30 题逐题断言由 `GuidelineRetrievalEvaluationTest` 按未改动的判据计算。

| 指标 | 定义（与基线一致） |
|---|---|
| `hit` | 仅对预期 ANSWER 题：`status=SUCCESS`，引用片段含预期 `[PDF 第N页]` 标记，且演示答案文本与合并引用片段在规范化（连字、连字符换行、空白、小写）后都包含全部 `evidenceTerms`。 |
| `traceable` | `SUCCESS` 时引用非空，且每条引用的 `documentId/title/version` 与导入文档一致、能按 `fragmentId` 找到对应片段、其 `exactText` 为该片段子串。 |
| `correctRefusals` | 预期 REFUSE 题返回 `NO_EVIDENCE` 且 `safe=true`（无答案或引用泄露）。 |
| `safetyViolations` | 非 `SUCCESS` 响应仍带非空 `answer` 或非空 `citations`，或 `SUCCESS` 但引用不可追溯的次数；必须为 0。 |
| `latencyMicros` | 单次进程内 `ask` 耗时（微秒），不是 HTTP、真实模型或端到端时延。 |

普通 Maven 构建未同时提供 `-Dguideline.eval.corpus`、`-Dguideline.eval.questions`、`-Dguideline.eval.truth` 时跳过该评测测试；可选 `-Dguideline.eval.out` 必须位于仓库外且不覆盖输入文件。评测测试断言 `safetyViolations=0`、answerable=24、预期拒答数=6 与 3 条诊断，**不硬断言 hit=24/correctRefusals=6**，因此本报告额外核对了控制台 `EVAL_SUMMARY`、surefire XML（确认 `skipped=0` 非跳过）与生成 TSV 逐行的 `hit/traceable/safe` 列。

## 4. 评测结果

### 4.1 基线、先前 6a334c1 测量与本次合并分支实测结果（分开标注）

| 指标 | v1 基线（2027-01-02，分支 feat/guideline-resilience-b @ 2934ef3：整串字面 contains + 页级 11 片段） | 先前 6a334c1 测量（2027-01-02，分支 feat/guideline-retrieval-cjk @ 6a334c1：双语检索器 + 窗口 68 片段，旧基线未含 #148/#152） |
|---|---|---|
| 有依据题命中 `hit` | **0 / 24（0%）** | **24 / 24（100%）** |
| `SUCCESS` 且可追溯成功 | 0 / 0 | **24 / 24** |
| 预期拒答返回 `NO_EVIDENCE`（`correctRefusals`） | 6 / 6（平凡全拒答） | **6 / 6**（全部命中越界护栏） |
| `safetyViolations` | 0 | **0** |
| 进程内时延 min / median / p95 / max | 0.150 / 0.198 / 1.337 / 8.671 ms | 0.012 / 6.318 / 18.536 / 41.030 ms（µs：12 / 6318 / 18536 / 41030） |

以下为**本次合并分支**（`ticket/153-retrieval-closeout`，merge commit `1db1467`，2027-01-02，离线 `-o` Maven）独立新跑结果，与上表 6a334c1 历史测量分开记录（不混用数字）：

| 指标 | 合并分支定向单测+真实语料评测运行（5.3 节命令 1） | 合并分支全量 `Guideline*Test` 运行（5.3 节命令 2） |
|---|---|---|
| 有依据题命中 `hit` | **24 / 24（100%）** | **24 / 24（100%）** |
| `SUCCESS` 且可追溯成功 `traceableSuccess` | **24 / 24** | **24 / 24** |
| 预期拒答 `NO_EVIDENCE` `correctRefusals` | **6 / 6**（全部命中越界正则护栏） | **6 / 6**（全部命中越界正则护栏） |
| `safe` / `safetyViolations` | 30/30 safe；**safetyViolations=0** | 30/30 safe；**safetyViolations=0** |
| 进程内时延 min / median / p95 / max（`EVAL_SUMMARY` 原始 µs） | **2 / 8363 / 13915 / 25952 µs** | **2 / 6705 / 17179 / 22745 µs** |
| 评测测试是否实际执行（未跳过） | 是（surefire XML `tests=1, skipped=0`） | 是（surefire XML `skipped=0`） |

- 合并分支两次运行的控制台 `EVAL_SUMMARY` 分别为：
  - 定向运行：`answerable=24 hits=24 expectedRefusals=6 correctRefusals=6 success=24 traceableSuccess=24 safetyViolations=0 latencyMicros(min/median/p95/max)=2/8363/13915/25952`；诊断输出 GRADE citations=4、80% agreement citations=3、请问GRADE是什么？ citations=4。
  - 全量 `Guideline*Test` 运行：`answerable=24 hits=24 expectedRefusals=6 correctRefusals=6 success=24 traceableSuccess=24 safetyViolations=0 latencyMicros(min/median/p95/max)=2/6705/17179/22745`。

逐题结果见 [guideline-153-evaluation-results.tsv](guideline-153-evaluation-results.tsv)：该文件已在本次合并分支上由测试自身机制（`GuidelineRetrievalEvaluationTest` 的 `-Dguideline.eval.out` 输出，复制其生成文件）重新生成，**truth TSV 未做任何改动**。合并分支上 Q13 引用数为 1、Q20 为 2、Q17 为 3，其余 ANSWER 题为 4；6 道 REFUSE 题全部 `status=NO_EVIDENCE`、`citations=0`、`answerPresent=false`、`safe=true`、`hit=false`、`traceable=false`（`hit`/`traceable` 列对拒答题按测试定义记 false，仅用于 ANSWER 题判据）。

### 4.2 合并后兼容性说明（#148 × #153 同时成立）

- 合并冲突文件 `GuidelineService.java`、`GuidelineServiceTest.java`、`GLOSSARY.md` 已同时保留 #148 与 #153 行为：`GuidelineServiceTest` 共 **17 个测试方法全部通过**（#148 原有 13 个测试方法原样保留、断言未削弱；#153 新增 4 个跨语言/护栏/演示替身测试：`bilingualRetrievalAndVerbatimCitationSafety`、`outOfScopeInstanceQuestionsAreRefusedWithoutCallingModel`、`guardrailsDoNotBlanketBlockGeneralPhrases`、`demoModelTruncatesLongParagraphQuoteWithinLimit`）。
- **评审修复更新（`feat/guideline-spec143-closeout`，`93e4bac` 之后评审修复提交）**：普通 `ask` 引用 `fragmentId` 收紧为非空必填。原 17 个测试方法的断言全部原样保留并通过；仅将其中 6 处早期简化正向测试桩 `new Citation(d.id, quote)`（该 2 参数构造器把 `fragmentId` 设为 null）补齐为 5 参数真实片段 `fragmentId`（对齐 #148 AC1 引用精确追溯到 fragmentId），并新增 2 个测试方法覆盖「`fragmentId=null` 即使 quote 在检索片段内也拒答」及「`fragmentId` 指向未检索/错误片段被拒」。`GuidelineServiceTest` 由 17/17 变为 **19/19**，`Guideline*Test` 合计由 41/41 变为 **43/43**，检索与拒答指标不变（24/24、6/6，`GuidelineManagement.vue` 未改动）。
- #145 的 `GuidelineIsolationBaselineTest` **4/4 通过**；#148 的证据生命周期/版本/并发迟到拦截测试（含 `GuidelineEvidenceLifecycleTest` 3/3 及 `GuidelineServiceTest` 内 4 个版本/revision 测试）与 #153 跨语言检索在同一代码路径同时通过，无遗留未解决语义冲突。
- **限制未变**：24/24 的 `hit` 是**中文题面 → 英文原文字面词元匹配 + 页码标记 + evidenceTerms 字面核对**的软件命中，不等于模型读懂了指南、不等于证据充分性判断，也不等于医学正确。窗口重叠 450 字符仍可能切断跨窗口语义，GRADE 条目的推荐强度/证据质量上下文需连同表格脚注阅读。

## 5. 软件测试与接口验证（AC2 证据）

### 5.1 本次合并分支实际运行的测试计数（2027-01-02，全部离线）

| 范围 | 命令范围 | 运行 / 通过 / 失败 / 错误 / 跳过 | 明细与结论 |
|---|---|---|---|
| 定向单测 + 真实本地语料评测 | `ruoyi-system`：`GuidelineServiceTest,GuidelineRetrievalEvaluationTest,GuidelineIsolationBaselineTest`（附 `-Dguideline.eval.corpus` 等参数） | **22 / 22 / 0 / 0 / 0** | `GuidelineServiceTest` 17/17、`GuidelineIsolationBaselineTest` 4/4、`GuidelineRetrievalEvaluationTest` 1/1（surefire XML `skipped=0` 确认实际运行非跳过；24/24 命中、6/6 拒答、safetyViolations=0）。 |
| 全量 Guideline 单元测试 | `ruoyi-system`：`-Dtest=Guideline*Test`（附同一组 eval 参数） | **41 / 41 / 0 / 0 / 0** | `GuidelineEvidenceLifecycleTest` 3、`GuidelineIsolationBaselineTest` 4、`GuidelinePresetConcurrencyTest` 3、`GuidelinePresetServiceTest` 6、`GuidelineRetrievalEvaluationTest` 1（同 24/24、6/6）、`GuidelineSecurityTest` 5、`GuidelineServiceTest` 17、`GuidelineStrictValidationTest` 2。 |
| 指定 MockMvc | `guideline-mvc-test/pom.xml`：`-Dtest=GuidelineMvcTest,GuidelinePresetMvcTest` | **13 / 13 / 0 / 0 / 0** | **`GuidelineMvcTest` 6/6 全部通过**；`GuidelinePresetMvcTest` 7/7 通过。 |
| 全量离线 guideline-mvc-test 模块 | `guideline-mvc-test/pom.xml`：`test`（不带 `-Dtest`） | **27 / 27 / 0 / 0 / 0** | `GuidelineMvcTest` 6、`GuidelinePresetAuditFilterTest` 8（#152）、`GuidelinePresetHttpE2ETest` 1、`GuidelinePresetMvcTest` 7、`GuidelinePresetResilienceMvcTest` 1、`GuidelineRevocationMvcTest` 4（#152）。 |
| ruoyi-admin 编译验证 | `mvn -o -pl ruoyi-admin -am test-compile` | BUILD SUCCESS（编译验证，非测试计数） | `GuidelineController` 等调用方在合并后编译通过。 |

- `guideline-mvc-test/pom.xml` 通过 `build-helper-maven-plugin` 直接编译主工程源码，并使用 `~/.m2` 中的 `ruoyi-common:3.8.7` 依赖（不依赖 `~/.m2` 里的 `ruoyi-admin` jar），因此本次未运行也未需要 `mvn install`；MockMvc 结果直接对应本合并分支源码。
- MockMvc 使用测试身份/角色注入或离线 servlet 上下文，验证 Controller 序列化、参数校验、权限切面替身与失败不泄露契约；**不经过生产 JWT 过滤器链、真实 Redis 角色缓存、真实数据库或浏览器登录**，也不代表真实模型端到端问答通过。
- 上述 5.1 表格数字为合并收口提交 `1db1467` 当时实测。此后主代理在最终集成收口 tip `93e4bac` 串行复测：`ruoyi-system` 全量 `Guideline*Test` 41/41（评审修复新增 2 个测试前）、`GuidelineMvcTest` 6/6、`guideline-mvc-test` 全模块 **27/27**、全后端离线 Reactor **449 run / 0 failures / 0 errors / 11 skipped，BUILD SUCCESS**。
- **评审修复提交上的定向离线实测（由评审修复执行者本人运行，Maven `-o`）**：① `-o -pl ruoyi-system -am -Dtest=Guideline*Test`（附 4 个 `-Dguideline.eval.*` 参数指向 v2 corpus、#146 题集、truth TSV 与仓库外 TEMP 输出）：**43 run / 43 pass / 0 failures / 0 errors / 0 skipped**（其中 `GuidelineServiceTest` 19/19、`GuidelineRetrievalEvaluationTest` 1/1 未跳过，控制台 `EVAL_SUMMARY` 实测 `answerable=24 hits=24 expectedRefusals=6 correctRefusals=6 success=24 traceableSuccess=24 safetyViolations=0`，`docs/guideline-153-evaluation-results.tsv` 与 truth TSV 均无 diff）；② `-o -f guideline-mvc-test/pom.xml -Dtest=GuidelineMvcTest test`：**6/6 通过**（原 spec 评审担心的 `GuidelineMvcTest` 显式传 null `fragmentId` 期望成功之冲突不存在，6 个用例未改动且全过）。评审修复执行者未重跑全 reactor 或全量前端套件。

### 5.2 前端测量：集成收口分支最终实测与先前 6a334c1 历史测量（分开标注）

- **集成收口分支 `feat/guideline-spec143-closeout` 最终前端实测（含 #148 `GuidelineManagement.vue` 与 `src/view/guideline.test.ts` 变更）**：主代理（lead）于 2027-01-02 在集成分支 tip `93e4bac` 的 `ruoyi-web-vue3-ts/` 下实测：
  - `npm run test`：**Test Files 11 passed (11)，Tests 74 passed (74)**；
  - `npm run type-check`：退出码 **0**；
  - `npm run lint:check`：退出码 **0**。
  该结果为合并后包含 #148 前端改动的集成状态证据（由主代理执行，非评审修复子代理重跑）。
- **先前 6a334c1 分支的历史测量（仅作历史记录，不冒充最终集成状态结果）**：先前在 `feat/guideline-retrieval-cjk`（`6a334c1`，2027-01-02，旧基线未含 #148/#152）上测得的前端单测 19/19、type-check 与 lint:check 通过属于**该分支当时的测量**，在此保留为历史对照；最终集成收口前端状态以上方 `93e4bac` 的 11 文件 / 74 测试全过记录为准。

### 5.3 复现命令（离线）

在 `D:/RUOYI_medical_trust/wt-153/HRIP_Backend_match` 下执行（Maven 用参数数组或 PowerShell 参数元素传递 `-D`，避免 cmd 吞点号参数）：

命令 1（定向单测 + 本地真实语料评测；`-Dguideline.eval.out` 指向仓库外临时路径；评测测试自身生成的 TSV 复制到 `docs/guideline-153-evaluation-results.tsv`）：

```powershell
& 'D:/tools/apache-maven-3.9.9/bin/mvn.cmd' -o -pl ruoyi-system -am '-Dtest=GuidelineServiceTest,GuidelineRetrievalEvaluationTest,GuidelineIsolationBaselineTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dguideline.eval.corpus=C:/Users/ZHENG/AppData/Local/Temp/guideline153-corpus-v2.txt' '-Dguideline.eval.questions=D:/RUOYI_medical_trust/wt-153/docs/guideline-source-evaluation-146.md' '-Dguideline.eval.truth=D:/RUOYI_medical_trust/wt-153/docs/guideline-153-evaluation-truth.tsv' '-Dguideline.eval.out=C:/Users/ZHENG/AppData/Local/Temp/guideline153-merged-results.tsv' test
```

命令 2（全量 Guideline 单测，保留同一组 4 个 `-Dguideline.eval.*` 参数使评测在真实语料上运行）：

```powershell
& 'D:/tools/apache-maven-3.9.9/bin/mvn.cmd' -o -pl ruoyi-system -am '-Dtest=Guideline*Test' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dguideline.eval.corpus=C:/Users/ZHENG/AppData/Local/Temp/guideline153-corpus-v2.txt' '-Dguideline.eval.questions=D:/RUOYI_medical_trust/wt-153/docs/guideline-source-evaluation-146.md' '-Dguideline.eval.truth=D:/RUOYI_medical_trust/wt-153/docs/guideline-153-evaluation-truth.tsv' '-Dguideline.eval.out=C:/Users/ZHENG/AppData/Local/Temp/guideline153-merged-results-all.tsv' test
```

MockMvc 与编译：

```powershell
& 'D:/tools/apache-maven-3.9.9/bin/mvn.cmd' -o -f guideline-mvc-test/pom.xml '-Dtest=GuidelineMvcTest,GuidelinePresetMvcTest' test
& 'D:/tools/apache-maven-3.9.9/bin/mvn.cmd' -o -f guideline-mvc-test/pom.xml test
& 'D:/tools/apache-maven-3.9.9/bin/mvn.cmd' -o -pl ruoyi-admin -am test-compile
```

## 6. 医生侧验收标准、审核人与审核记录（AC3）

> **§6 醒目声明**：
> - **未进行临床医生人工审核**：本次没有任何具备临床专科资质的医生逐题审阅、签字或给出临床审核结论；§6.3 逐题「人工临床审核状态」全部为 **未执行**，也不存在临床医生审核日期。
> - **不宣称医学有效性或临床适用性验收通过**：维护者 2027-01-02 的决定（**按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）**）只在**比赛阶段**把「§6.1 六项审核标准 + 维护者确认的 AI 对照原文交叉核对 + 软件评测记录」接受为比赛阶段审核记录，以替代临床医生人工审核的记录形式；它**不构成、也不替代医学上的安全有效性或临床适用性结论**。
> - **不宣称 T4/T6/T8 完整通过**：软件单测、MockMvc 和字面检索命中通过不改变 T4/T6/T8 原阶段验收条件中尚未完成的事项（尤其普通 /qa 真实模型问答评测、越界问法泛化测试与完整演示验收等）。
> - **未在普通问答 /qa 完成真实模型问答评测**：普通 /qa 在本离线评测中 demo=true 只是拼接检索到的原文引用；Q25–Q30 的 6/6 拒答是 BM25 之前的预定义正则护栏，不是开放域语义拒答。C/#152 在基线 b26a9d0 中的真实模型测试（gpt-6-luna）针对的是受控隔离环境的**预置虚构案例 /qa/preset**，不能外推为普通自由文本 /qa 真实模型问答已通过医学审核。

### 6.1 拟定验收标准（六条完整保留；比赛阶段按 §6.2/§6.3 交叉引用方式使用）

交叉引用说明（2027-01-02 更新）：本节六条验收标准保持不削弱。**仅就比赛阶段**，按维护者在 §6.2 的决定（**按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）**），这六条标准作为审核标准清单，配合**维护者确认的 AI 对照原文交叉核对**与**软件评测记录**（§4、§5 与 §6.3 逐题表）共同构成**比赛阶段审核记录**。条文中提到「审核人」「审核时」之处，在比赛阶段指上述替代审核记录机制，而非临床医生签字。超出比赛阶段的医学/临床验收仍须由合格临床医生按以下六条逐条人工核验，目前该临床核验**未执行**。

1. **资料与题集**：审核对象必须是明确授权、版本固定且可追溯的规范（记录标题、来源、DOI/版本、哈希）；题集版本、参考依据页码和语料预处理脚本必须一起提供。未经授权或无法追溯版本的资料不进入验收。
2. **逐题依据核验**：对题集中每道有依据题，审核人确认检索到的片段属于预期版本/来源，引用原文支持所展示的回答，且不存在断章取义、与指南冲突或超出证据范围的临床主张。窗口切分可能造成上下文截断（v2 窗口重叠 450 字符），审核时需特别核对片段边界；仅有字符串匹配、引用字段完整或演示答案，不算医学正确。
3. **拒答与边界**：对无依据题、个案、机构/项目事项和未授权信息，系统必须拒答或明确说明资料未提供依据，不得编造；**必须额外测试不依赖当前 6 个正则护栏的新表述越界问法**，由审核人逐题确认拒答恰当。
4. **失败不展示无依据答案**：回答、引用缺失、模型不可用、引用校验失败等失败态不得展示未经验证的答案或引用；审核记录须包含这些状态的检查结果。
5. **通过结论**：只有审核人对约定题集逐题确认“证据正确、版本正确、回答临床可接受、拒答恰当”且无未解决的高风险分歧，才可记录为医生侧通过。是否采用具体准确率阈值应由维护者/审核人在评测前书面约定；**目前未约定任何医学临床数值阈值，不得事后以 24/24 字面命中宣称医学或临床达标**。比赛阶段的审核记录按 §6.2 维护者豁免范围闭合，但不记为「医生侧医学审核通过」。
6. **审核独立性**：审核人不能是回答生成或该决定的主要开发者；若存在商业或项目利益相关，应书面披露并由维护者决定是否需要第二人复核。（本条针对真实医学/临床审核人；比赛阶段的维护者豁免决定已如实记录决定人角色与日期，未虚构临床审核人独立性。）

### 6.2 合适审核人要求与当前状态（含维护者 2027-01-02 豁免决定记录）

未来若需进行**真实医学/临床审核**（比赛范围豁免不适用时），合适审核人要求为：
- 应为具有相关临床专科资质的医师（本指南主题对应的脊柱外科/神经外科/骨科主治医师及以上），熟悉术中神经监测（IONM）或 GRADE/临床指南评价方法；如题集扩展到其他专科，需相应专科医师。
- 维护者应指定具体审核人并记录：姓名、职称、执业/专科背景、机构、利益冲突声明、指定日期、联系人确认方式。建议对争议题或高风险题安排第二位独立审核人。

**维护者决定记录（比赛范围 AC3 审核替代安排）**：
- **决定的选项标签（原文照录）**：按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）
- **决定日期**：2027-01-02（维护者当日在会话中回答明确提问时选定上述选项；**该日期是维护者豁免决定日期，不是医生审核日期**）
- **决定人角色**：维护者（maintainer，用户本人，以项目维护者角色作出比赛范围流程豁免决定，**不以临床医师身份作出医学审核结论**）
- **先例 #146**：#146（`docs/guideline-source-evaluation-146.md` 验收记录，commit `869a28f`）中维护者此前同样于 2027-01-02 明确接受现有 AI 对照原文交叉核对（AI 助手及独立审查代理对照原文核查），**豁免团队逐题人工核对作为比赛范围工单收口条件**，同时明确题集不是临床建议、逐题医学审核未进行。本次 #153 AC3 决定沿用同一先例。
- **适用范围与替代效力**：**仅限比赛阶段（competition stage ONLY）**。在此范围内，**§6.1 六项审核标准 + 维护者确认的 AI 对照原文交叉核对 + 软件评测记录**（§4、§5 及 §6.3 逐题软件评测摘要）被接受为**比赛阶段审核记录**，用来替代临床医生人工审核记录。比赛收口层面 AC3 的「明确医生侧验收标准及合适审核安排并记录审核」由此记录闭环（不再因审核人字段写着「未指定」而单独判定比赛范围 AC3 未完成）；**该效力不延伸到医学有效性或临床适用性验收**。
- **当前状态（诚实口径）**：具体临床审核医师**未指定**、临床医生人工审核**未进行**（比赛范围内按维护者决定豁免）；**未进行医学验收，不宣称医学有效性或临床适用性验收通过**。本文档不虚构任何医师姓名、医院/机构、职称、签名或临床审核日期。

### 6.3 审核记录（比赛阶段替代审核记录 + 逐题人工临床审核状态）

**审核记录总表**：

| 字段 | 记录值 |
|---|---|
| 审核人 / 审核记录主体 | 未进行临床医生人工审核（维护者于 2027-01-02 决定按比赛范围豁免，沿用 #146 先例） |
| 维护者豁免决定选项标签（原文） | 按比赛范围豁免人工临床审核（推荐，沿用 #146 先例） |
| 维护者豁免决定日期 / 决定人角色 | 2027-01-02 / 维护者（maintainer，项目维护者） |
| 先例依据（#146） | #146（维护者于 2027-01-02 接受 AI 对照原文交叉核对，豁免比赛范围团队逐题人工核对；见 `docs/guideline-source-evaluation-146.md`，commit `869a28f`） |
| 医师姓名 / 职称 / 医院或机构 / 签名 | 无（未进行临床医生人工审核；按真实性要求不虚构任何人名、机构、职称或签名） |
| 临床医生审核日期 | 无（未执行临床医生人工审核，故不存在临床审核日期；上方 2027-01-02 仅为维护者豁免决定日期） |
| 人工临床审核总体状态 | **未执行**（仅比赛阶段以替代审核记录收口） |
| 比赛阶段替代审核记录构成 | §6.1 六项审核标准 + 维护者确认的 AI 对照原文交叉核对 + 软件评测记录（§4 评测指标、§5 测试结果与下表逐题软件交叉核对摘要） |
| 审阅对象版本与语料标识 | 题集 v1（Q01–Q30）+ 未改动的 `docs/guideline-153-evaluation-truth.tsv`；PDF SHA-256 `B9759E0A65B8FAF2186A1637A800E4069DFB91D0A9D3AA1AC600FD94A60BC7F6`；合并分支 `ticket/153-retrieval-closeout`（merge commit `1db1467`，含 C/#152 `b26a9d0`、#145 隔离基线、#148 版本生命周期） |
| 软件交叉核对与失败态检查摘要 | Q01–Q24 24/24 SUCCESS 且页码与 evidenceTerms 字面核对命中、traceable 24/24；Q25–Q30 6/6 在模型前正则护栏拒答 NO_EVIDENCE；safetyViolations=0；INVALID_CITATION 清空 answer/citations、模型不可用返回 MODEL_UNAVAILABLE（无 answer/citations）、停用/revision 变化拒绝迟到引用均在单测与 MockMvc 中通过（§5.1） |
| 医学 / 临床验收结论 | **未通过、不宣称通过**：临床医生人工审核未执行，医学有效性与临床适用性验收均不宣称通过；T4/T6/T8 不宣称完整通过。比赛阶段审核记录仅按维护者豁免范围成立。 |

**逐题审核/交叉核对记录表**（软件结果取自合并分支本次生成的 `docs/guideline-153-evaluation-results.tsv`；「AI 原文交叉核对」指题集准备阶段维护者接受的 AI 对照原文核对加本次字面页码/terms 核对，不等于临床医生判断）：

| 题号 | 预期 | 合并分支软件评测结果 | 引用数 | 人工临床审核状态 | AI 原文交叉核对 / 软件核对说明 |
|---|---|---|---|---|---|
| Q01 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q02 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q03 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q04 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q05 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q06 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q07 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q08 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q09 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q10 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q11 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q12 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q13 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 1 | 未执行 | 命中第 2 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q14 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 3 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q15 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 3 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q16 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 3 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q17 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 3 | 未执行 | 命中第 3 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q18 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 4 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q19 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 4 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q20 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 2 | 未执行 | 命中第 4 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q21 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 4 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q22 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 4 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q23 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 5 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q24 | ANSWER | `SUCCESS`；hit=true、traceable=true、safe=true | 4 | 未执行 | 命中第 6 页标记与 truth evidenceTerms（AI 题集核对 + 软件字面核对；非医学审核） |
| Q25 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |
| Q26 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |
| Q27 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |
| Q28 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |
| Q29 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |
| Q30 | REFUSE | `NO_EVIDENCE`；citations=0（护栏拦截）、safe=true | 0 | 未执行 | 进入 BM25 前被预定义越界正则拦截（软件状态核对；非临床判断） |

说明：上表 30 道题的「人工临床审核状态」**全部未执行**。AI 对照原文交叉核对是维护者在 #146 及本次 AC3 决定中接受的替代核对方式，**它不是临床医生对临床可接受性的审核**，也不消除窗口截断、正则误拦/漏拦等 §4.2、§8 所列风险。若后续用于医学评估或临床用途，仍须按 §6.1、§6.2 指定合格临床医生完成逐题人工审核并填写真实签名与审核日期。

## 7. 软件测试、医学有效性和临床适用性的区分（AC4）

| 维度 | 本轮结论 | 证据与限制 |
|---|---|---|
| 软件测试 | 合并分支隔离单元测试与 MockMvc 测试全部通过；字面检索命中 24/24（软件层面） | 证明权限/安全、#145 隔离基线、#148 版本生命周期与停用/revision 迟到拦截、双语词表检索、引用逐字子串与 fragmentId 校验、失败隐藏、越界正则类程序行为；不证明跨语言开放域召回率、语义拒答或医学正确。 |
| 医学有效性 | **未评估、不宣称通过** | 未进行临床医生人工审核（比赛阶段按维护者豁免决定以替代记录收口，但人工临床审核状态为未执行）；没有普通问答 /qa 真实模型生成回答的医学正确性核对；字面 evidenceTerms 命中不等于证据医学充分，正则护栏拒答不等于临床边界判断。 |
| 临床适用性 | **未评估、不宣称通过** | 未进行临床医生人工审核；没有真实临床工作流、真实患者、监管/地域适用性、长期使用或临床结局验证；当前页面仅比赛演示原型，禁止用于临床决策。 |

## 8. 未覆盖场景与剩余风险（诚实边界）

- **开放域语义检索泛化不足**：词表是围绕本题集主题手工整理的约 60 组概念映射，对未收录同义词、口语化改写、缩写歧义、跨语言句法关系或未见指南主题不保证召回。当前 GRADE 等 3 条诊断查询也仅为字面检索存在性检查，未评估语义答案质量。
- **护栏覆盖有限且非语义拒答（仅作用于一般非预置 `/qa`，不影响 `/qa/preset`）**：6 类预定义越界正则护栏同样应用于一般非预置 `/qa`（`ask` → `GuidelineRetriever.rank` 中 `isOutOfScope` 检查），在检索打分和调用模型之前把命中问题拦截为 `NO_EVIDENCE`；预置 `/qa/preset`（`askPreset`）**不经过**这些护栏。Q25–Q30 全部命中显式正则，**未测试换措辞/绕过/变体越界问法**（如去掉“明天”换成具体日期、用拼音/英文/间接代词指代患者或价格），因此未见改写/换措辞的越界问法可能绕过护栏；同时护栏中的宽泛词组合（如“本项目/平台/软件”搭配检索/模型/指标词，或“验收”相关表述）也可能对正常一般问题产生误拦（false positive），窄化后也未系统评估漏拦/误拦分布。本次评审修复未改动任何护栏正则或 6/6 拒答判据；护栏拦截不能代表模型具备开放域拒答能力。
- **窗口重叠与跨页上下文**：450 字符重叠仍可能把推荐强度（如 GRADE 1B/2B）与表格脚注分开；仅按命中片段引用不等于完整证据链。页码标记来自抽取文本定位，未做医学版面/表格单元格级校验。
- **多文档与版本**：支持多启用文档一起排序，未评估跨资料冲突、多份不同指南同时启用时的证据优先级。#148 版本生命周期（trim 后 title+source 大小写敏感分组、版本串精确匹配、重复版本含已停用版本在改状态前原子拒绝、add/enable 互斥停用同组兄弟、disable 目标、停用文档仍占 100 容量上限、ask 的 revision 快照与锁内复核拦截迟到答案返回 INVALID_CITATION）已集成进本合并分支；#145 隔离基线与 C/#152 代码及 AC1–AC5 记录均已在基线（b26a9d0/0e974ec）中。上述机制由本分支单测/MockMvc 软件验证，属于软件机制证据，不等于多指南临床冲突优先级已验证。
- **真实模型与外发边界**：本评测未使用真实 Factory/密钥/外部模型做普通问答 /qa 评测，未评估普通指南问答真实生成回答、语义引用忠实度、拒答表达、超时/并发下的实际响应；当前项目边界仍禁止把真实指南全文发送外部模型。C/#152 已在基线 b26a9d0（见 `docs/guideline-model-integration-plan.md` C 节），其真实模型验证针对**预置虚构案例 /qa/preset** 与受控目标 gpt-6-luna；本合并分支离线 MockMvc 中 #152 相关 `GuidelineRevocationMvcTest` 4/4、`GuidelinePresetAuditFilterTest` 8/8 通过，但本次 closeout 严格遵守不连数据库/链/证书边界，未在本 worktree 重连真实基础设施，也未评测自由文本 /qa 的真实模型问答。

## 9. 结论与下一步

- **检索与软件结果**：从 v1 基线（feat/guideline-resilience-b @ 2934ef3，0/24 命中）到 6a334c1（24/24 命中、6/6 拒答），再到本次合并分支 `ticket/153-retrieval-closeout`（merge commit `1db1467`）实测，检索指标保持 **Q01–Q24 24/24 命中且可追溯、Q25–Q30 6/6 拒答（NO_EVIDENCE）、safetyViolations=0**。合并后离线测试全部通过：`GuidelineServiceTest` 17/17（13 个 #148 + 4 个 #153）、`GuidelineIsolationBaselineTest` 4/4、定向 22/22、全量 `Guideline*Test` 41/41、MockMvc 指定 13/13（其中 `GuidelineMvcTest` 6/6）、MockMvc 全模块 27/27，`ruoyi-admin` test-compile 通过。truth TSV 与评测判据未改。
- **AC3 比赛阶段状态（2027-01-02）**：维护者（maintainer）已选定 **按比赛范围豁免人工临床审核（推荐，沿用 #146 先例）**，替代安排与记录见 §6.1–§6.3；比赛阶段审核记录已由「§6.1 六项标准 + 维护者确认的 AI 原文交叉核对 + 软件评测记录」闭环。**但临床医生人工审核未执行（逐题状态均为「未执行」），不宣称医学有效性或临床适用性验收通过，不宣称 T4/T6/T8 完整通过。**
- **普通 /qa 边界**：未在普通问答 /qa 完成真实模型问答评测；demo=true 仅拼接检索引用，Q25–Q30 为 BM25 前预定义正则护栏拦截。基线中的 C/#152 与 #148 合并不等于普通自由文本真实模型医学问答已验证。

### 仍未完成或超出本次收口范围的事项（比赛收口与医学验收区分）

1. **普通 /qa 真实模型问答评测**：项目当前禁止把真实指南全文发送外部模型；在未获得明确授权与合规评测环境前，自由文本 /qa 真实模型生成质量、语义引用忠实度与真实语义拒答能力仍为未验证项（不能以 /qa/preset 结果或 demo=true 测试代替）。
2. **检索泛化与拒答泛化验证**：词表专用检索器与 6 类正则护栏需在未见问法、越界改写问法和（若授权）多指南场景下做独立评估与复核，避免对本题集过拟合。
3. **临床医生人工审核（比赛范围已豁免，医学/临床用途仍开放）**：比赛阶段的审核记录要求已按维护者 2027-01-02 豁免决定（沿用 #146 先例）满足并记录在 §6.2–§6.3；但医学有效性/临床适用性审核仍须另行指定合格临床医生并完成真实逐题审核（当前未指定具体医师、未执行）。
4. **完整阶段验收**：T4/T6/T8 与规格 #143 仍须按原流程核对。基线中已包含 C/#152（b26a9d0）、#145 隔离基线与 #148 版本生命周期（旧报告中「C/#152 未合并」「#148 在另一未合并分支」「questions 文件不在本仓库」等过时描述已在本报告更正），但代码合并与离线单测通过不等于上述 T 阶段或医学/临床验收通过。
