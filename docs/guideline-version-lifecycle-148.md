# 指南版本、切分与重启边界（#148）

> 本文件记录票 #148 三条验收标准对应的实现规则、实证测试与诚实边界。T3 原始标准文本已由 #144 恢复并核对（见 `docs/guideline-t0-t10-acceptance-baseline.md` 附录 A T3），满足票 AC2 的前提条件；但当前原型**并未完整满足 T3 原始标准全部要求**，本文件不作“T3 完整通过”宣称。

## 1. 票级验收标准与对应证据

1. **AC1：通过隔离导入、列表、启停、问答验证版本及切分行为，引用可追溯至有效版本和片段。** 规则与测试见 §2–§4。
2. **AC2：验证并记录持久化与重启行为；对应 T3 原始标准未核对前不宣称完整验收。** T3 原文已由 #144 恢复核对；持久化与重启实测见 §5，逐条 T3 对照见 §6。
3. **AC3：未另行授权不连接、修改、初始化或迁移现有数据库；仅使用虚构或明确获授权资料。** 本票未新增任何数据源、Mapper、SQL 或链交互；测试只用虚构文本与 MockMvc 注入角色身份（详见 §7）。

## 2. 版本身份、分组互斥与原子导入规则

- **分组身份**：`title.trim()` + `source.trim()` 精确相等（区分大小写）。同标题不同来源、或同来源不同标题都属于不同组，互不影响启停状态。
- **版本标识**：`version.trim()` 作为不透明字符串精确比较，区分大小写，**不做语义化版本（semver）排序或大小推断**（例如 `"v1"` 与 `"1"` 是不同版本字符串）。
- **重复版本拒绝**：同组内任意已存在的版本字符串（**无论当前启用还是已停用**）再次导入都会抛出 `IllegalArgumentException("Guideline version already exists")`，不覆盖原文、不生成第二份片段，也不会改变任何已有文档的启用状态。
- **新版本自动切换**：导入新版本成功后自动 `enabled=true`，并自动停用同组（同 trim 后 title+source）其他所有启用中的版本；其他组的版本不受影响。
- **手动启停互斥**：`enable(id)` 会先停用同组其他启用版本再启用目标版本；`disable(id)` 只停用目标版本（此时若同组无其他启用版本，该组处于无启用版本状态）。对不存在的 `id` 返回 `false`，接口层返回 `Guideline not found`。
- **容量与字段上限（先校验、后变更）**：`documents.size()` 上限 **100 篇，已停用版本同样占用额度**（无删除入口，停用/自动切换不会释放名额）；字段长度上限为 `title` 200、`source` 200、`version` 100、`content` 100000 字符，四个字段均不可为空白。所有非空、容量与长度校验以及重复检查都在修改启用状态或写入 `documents` **之前**完成，因此导入失败是原子的：不会写入半成品，也不会误停已有版本。

## 3. 切分规则与片段标识（实测规则）

- 切分前先对整体 `content.trim()`，随后仅按正则 `\r?\n\s*\r?\n`（即至少一个空行分隔，空行内可含空格/Tab，兼容 LF 与 CRLF）切分：
  - 段落**内部的单个换行保留**，不会被拆成两个片段；
  - 每个保留片段的文本**不再单独 trim**（保留其首尾行内空格），因此 `exactText`/`text` 与导入原文子串严格一致；
  - 纯空白片段被跳过（`!paragraph.trim().isEmpty()`），随后对保留片段连续编号 `paragraph-1`、`paragraph-2`、…，编号不因空段而跳号。
- `fragmentId`（`paragraph-N`）**只在所属文档内唯一**；定位全局唯一切片必须联合 `documentId`（同时携带 `title` 与 `version`）。
- 检索匹配时传给模型的 `evidence` 是只含命中片段的投影 `Document`，投影片段保留原始 `paragraph-N` ID，投影 `content` 由命中片段以 `\n\n` 连接，不会把未命中段落泄露给模型；原 `documents` 中的完整原文不变。

## 4. 问答命中范围、引用可追溯与并发防陈旧

- **只检索启用版本**：快照筛选 `d.enabled == true` 的文档；已停用或已被新版本自动停用的文档既不产生证据也不产生引用，停用全部后返回 `NO_EVIDENCE` 且 `citations=[]`。
- **匹配方式（双语 BM25 检索器，非单纯字面 contains）**：普通问答 `ask` 对锁内快照出的启用文档（`d.enabled`）的全部 `paragraph-N` 片段调用 `GuidelineRetriever.rank(question, enabled)` 打分排序：使用内置 **81 组**中文术语→英文短语映射（`LEX`）按最长词优先去重叠扩展双语概念，并补充编号概念（建议N→recommendation N）与英文/数字/百分号词元概念，计算词形归一后的 BM25（K1=1.2、B=0.75）概念词分（除以概念词数平方根）、短语命中加成、概念位置邻近度加成（PROXIMITY_BONUS=4.0）及概念加权覆盖率。入选门槛：top-1 须同时满足 `score >= MIN_SCORE(4.0)` 且加权覆盖率 `coverage >= COVERAGE_THRESHOLD(0.5)`，再按分数降序选取 `score >= 4.0` 且 `score >= RELATIVE_SCORE_RATIO(0.45) * topScore` 的最多 **MAX_PICKED=4** 个片段；无达标片段时返回 `NO_EVIDENCE` 且不调用模型。传给模型的 evidence 只保留各文档入选片段的投影，标题/正文无关的片段不会入选。
- **searchTerm 的实际角色与越界正则护栏**：`searchTerm(question)`（小写归一、去末尾标点/空白及有限中文前后缀，长度 <2 视为空）在合并代码中**不再作为唯一匹配条件**，仅由 `GuidelineRetriever.rank` 在该小写字面子串出现于候选片段语料时（`literalInCorpus`）额外赋予 `LITERAL_PHRASE_WEIGHT=6.0` 的分数与覆盖率权重；未命中该字面子串的问题仍可通过双语概念与 BM25 得分入选。普通非预置问答在 `GuidelineRetriever.rank` 入口、BM25 打分与模型调用**之前**先经 6 类预定义越界正则护栏（`OUT_OF_SCOPE_GUARDS`）拦截（命中返回空检索 → `NO_EVIDENCE` 且不调用模型）；预置 `askPreset` / `/qa/preset` 不经过 `GuidelineRetriever`，不受该检索与护栏链路影响。
- **Citation 字段与精确语义**：后端最终回填 `Citation(documentId, title, version, fragmentId, exactText)`，且 `quote == exactText`。模型引用模式（非预置 `ask`）下，`exactText` 即模型给出的 `quote`：后端在同一 `synchronized (documents)` 临界区内先核对 `answer` 非空白且长度 ≤ `MAX_ANSWER_LENGTH=8000`、`citations` 为 1..20 条（否则 `INVALID_CITATION`），再逐条校验：`citation.documentId` 非空且等于本轮入选证据文档 ID、**`citation.fragmentId` 必须非空且精确等于该文档本轮检索入选片段的 `fragment.id`**、`quote` 非空白且长度 ≤ `MAX_QUOTE_LENGTH=4000` 且**是该指定 `fragmentId` 片段 `fragment.text` 的逐字子串**（`GuidelineService.java:291-307`；不再要求 quote 包含检索词，**也不再允许 `fragmentId=null` 通配匹配首个包含该 quote 的片段**）；若模型给出非空 `citation.title`/`citation.version`，还须分别等于该证据文档的 `title`/`version`，且当前文档 `title`/`version` 与证据快照一致。因此 `exactText` 保证是该入选片段内的精确原文子串（不一定等于整段全文，整段原文可由 `documentId` + `fragmentId` 定位）；任一校验失败返回 `INVALID_CITATION`、`answer=null`、`citations=[]`。预置 `askPreset` 同样要求 `fragmentId` 非空并逐字匹配（`GuidelineService.java:371-383`）。内置演示替身（`demo=true` 使用默认内置 Model）不是只引首个片段全文，而是按顺序遍历入选片段，最多取 `MAX_PICKED=4` 条引用，每条 `quote` 取片段文本（超过 `MAX_QUOTE_LENGTH=4000` 字符时截断为前 4000 字符前缀 `fragment.text.substring(0, MAX_QUOTE_LENGTH)`，`GuidelineService.java:223-234`），答案为固定前缀 `演示替身，仅展示匹配原文；检索匹配不证明医学充分性，不构成医疗建议：` 加所选 `quote` 以 `\n\n` 拼接；若加入某条会使已累积长度（含前缀与换行分隔）超过 `MAX_ANSWER_LENGTH - 100 = 7900` 则跳过该片段，保证总答案不超长度预算；非演示成功回答则前缀 `仅验证引用出自检索原文片段，不证明医学充分性；不构成医疗建议。`（`GuidelineService.java:315`）。
- **迟到回答拒绝**：`ask` 在锁内取启用文档与 `documentRevisions` 快照，在锁外调用模型，返回前再次在锁内核对**所有参与检索的 evidence 文档**仍处于启用状态且 revision 未变（含被引用和未被引用的证据）。期间若发生停用、重新启用、新版本导入导致兄弟版本停用或正文/状态变化，一律返回 `INVALID_CITATION`、`answer=null`、`citations=[]`，不会输出陈旧版本答案或伪造引用。

## 5. HTTP/前端契约、持久化与重启实测

### 5.1 接口与角色

| 接口 | 角色 | 行为与错误契约 |
| --- | --- | --- |
| `POST /medical/guidelines` | `admin` | JSON 文本导入（`title/source/version/content`）。字段非法、超限、超容量或重复版本返回 HTTP 200 + `code=500` 的 `AjaxResult.error(msg)`，`msg` 含具体原因；非法 JSON 或字面 `null` 请求体由 Spring 拒绝（HTTP 400）。 |
| `GET /medical/guidelines` | `admin` | 返回当前进程内全部导入文档（含 `id/title/source/version/content/enabled`），doctor/patient 等角色调用返回 403。 |
| `POST /{id}/disable`、`POST /{id}/enable` | `admin` | 成功返回 `code=200`；目标 ID 不存在返回 `code=500` + `"Guideline not found"`。 |
| `POST /medical/guidelines/qa` | `doctor` | `{"question","demo"}` 返回 `Answer`（`status/answer/citations/demo`）。空白/缺失/超 500 字问题现在由 Controller 捕获 `IllegalArgumentException` 返回 `AjaxResult.error(msg)`（不再让异常逃逸成未处理 500）；字面 `null` 请求体为 HTTP 400。 |

本票范围外说明：`/medical/guidelines/qa/preset` 预置案例链路由既有测试覆盖，未在本票改动其契约。

### 5.2 前端交互修复与核验

- **已修复缺陷 1（导入失败吞掉具体原因）**：原 `GuidelineManagement.vue` 在导入失败时只显示笼统的 `导入失败，请重试。`（基线文档 T3 缺口亦指出此点）。现在显示 `导入失败：<后端 msg>`，保留表单输入不清空、不重复拉取列表。
- **已修复缺陷 2（启停失败无具体原因且列表不刷新）**：启用/停用 API 失败现在分别提示 `启用失败：<原因>` / `停用失败：<原因>`（用户主动取消确认框不报错），并重新调用 `load()` 与服务端权威状态对齐，避免本地状态与服务端漂移。
- **已核验无需改动项**：`api/guideline.ts` 的 `GuidelineDocument` 与 `GuidelineAnswer`（含 `documentId/title/version/fragmentId/exactText/quote`）字段与后端一致；问答页 `GuidelineQuestion.vue` 仅在 `status==='SUCCESS'` 且引用各追溯字段齐全非空时展示引用卡片（title、version、documentId、fragmentId、exactText），问题编辑或新回答后旧引用不会残留（测试覆盖，未修改该组件）。

### 5.3 持久化与重启行为（如实结论：无持久化，重启全部丢失）

- 导入的指南仅保存在 `GuidelineService` 实例私有的 `LinkedHashMap<String, Document> documents` 与 `documentRevisions` 中：**无磁盘文件、无数据库表/Mapper、无索引库、无区块链写入**。版本分组、启用/停用状态、UUID 主键、判重历史、修订号全部只在内存中。
- **Spring 上下文重建/进程重启后**：`documents` 从空列表开始；重启前导入的所有文本、版本记录与启停状态**全部丢失且不可恢复**；重启前的旧 `documentId` 调 `enable`/`disable` 返回 `Guideline not found`；重启后可以用相同 `title/source/version` 重新导入（判重历史同样被清空）。预置演示证据（`listPresetEvidence()`）来自代码内置只读目录，重启后同样恢复初始状态，与手动导入集合相互独立。
- **多实例不共享**：同一 JVM 内两个并存 Spring 上下文拥有各自独立的 `GuidelineService` 实例，互相看不到对方导入的文档，也不会共享启停或判重状态。
- **实证方式与边界**：`GuidelineMvcTest` 通过关闭 `AnnotationConfigWebApplicationContext` 并新建上下文、`MockMvc` 重新挂载来模拟重启（同一 JVM 内重建容器），以及同时启动两个上下文验证多实例隔离。由于实现完全没有磁盘/DB 落盘写入，容器重建与 JVM 进程重启对导入集合的效果等价；但**本票未做生产部署环境的多节点真实重启演练**，也未做磁盘持久化恢复验收。管理界面顶部已明确提示“指南仅保存在当前服务进程内，重启后丢失”。

## 6. T3 原始标准逐条对照（不宣称完整 T3 通过）

T3 原始标准已由 #144 恢复并核对。按附录 A T3 原文逐项对照：

**验收锚点**：
1. “导入一份文档后，能列出其标题、版本和处理状态。” → 满足（本原型以 `enabled` 映射为“启用/已停用”状态）。
2. “任意一个片段能回溯所属文档和版本。” → 满足（`Citation` 同时含 `documentId`、`title`、`version`、`fragmentId`、`exactText`，且 `fragmentId` 为原文切分片段号，引用只能来自当前启用版本）。
3. “解析失败有明确提示，不产生可查询的半成品。” → **部分满足**：不支持 TXT/DOCX/PDF 二进制解析，因此不存在文件解析阶段；对 JSON 文本字段为空、超长、超容量或重复版本等导入校验失败，后端返回具体原因、前端回显原因，且失败原子性经测试验证（不写入半成品、不改变既有启停）。
4. “普通用户不能通过猜测文件路径绕过权限下载原文。” → 平凡满足：导入内容不落盘到 `/profile/**` 或任何公开静态目录，不存在文件下载 URL 或原文查看接口；列表/导入/启停接口均限 `admin`（doctor/patient 访问 403），问答接口限 `doctor` 且只返回匹配片段引用。尚未建设经鉴权的完整原文查看接口。

**“做什么”中仍未满足的原始要求**（明确列为边界，不混入 AC1 通过结论）：
- 无导入时间字段（第 2 条要求保存导入时间）；片段无章节/页码元数据（第 3 条，仅有 `paragraph-N` 顺序号）；
- 无文件格式解析能力（不支持 TXT/DOCX/PDF 上传或二进制解析，仅支持 JSON 纯文本字段导入）；
- 纯内存易失存储、无数据库/磁盘持久化与备份恢复（本票按范围约束刻意不做落库）；
- 无专门的鉴权原文查看/下载接口（不落地文件所以无法通过路径猜测下载，但也尚无原文全文查看接口）。

注：`docs/guideline-t0-t10-acceptance-baseline.md` 中部分 T3 缺口描述（如“无版本语义/多版本同时启用”“导入失败只显示笼统提示”“无重新启用入口”）对应 `b118e92` 与本票修复前的快照，该基线文档不属于本票文件所有权，本文件记录当前最新事实。

## 7. 测试与资料边界

- 所有测试仅使用虚构标题、虚构来源与虚构医学文本（如“星芒指南”“虚构蓝花指南”）以及 MockMvc 注入的虚拟角色身份，不使用真实指南 PDF，不外发任何资料，不验证临床有效性或医学正确性。
- 未连接、初始化、迁移或修改任何数据库、区块链节点、证书或密钥；未读取或提交 `factory-model-config.example.ps1`；未对 GitHub issue 做修改、评论或关闭操作。

## 8. 定向测试命令（均在 worktree 内执行）

```powershell
# 后端 Service 单测（HRIP_Backend_match 目录，Java 11 离线）
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -pl ruoyi-system -am '-Dtest=GuidelineServiceTest,GuidelineEvidenceLifecycleTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
# 后端 MockMvc 生命周期/权限/重启测试（HRIP_Backend_match 目录）
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -f guideline-mvc-test/pom.xml '-Dtest=GuidelineMvcTest' test
# 前端定向测试与静态检查（ruoyi-web-vue3-ts 目录）
npx vitest run src/view/guideline.test.ts
npm run lint:check
```
