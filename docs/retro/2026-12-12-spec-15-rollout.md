# 复盘：spec #15「可信医疗数据平台收口」的实施过程

> 修订：2026-12-12 第二轮核对——校正 5 条事实、补 3 条新发现（§3.7 检查接线表、§4 建议追踪表、附录 A 复核记录），并更正本文初稿里一条错误建议（换行符不能靠一次 `--fix` 解决，见 §3.7）。
> 落地：2026-12-12 晚——建议 1（接门禁）已执行，实测结果与两处新发现见附录 B。
> 复盘对象：2026-12-12 按 `/implement-spec` 实现 issue #15 下全部六张实施票（#19–#24）的全过程。
> 结论先行：交付是完整的、验证是真的；但**整个过程靠"我记得要跑"在维持质量**。仓库有测试、有类型检查、有 lint 脚本，**检查也接了线——接在构建上**，却没有任何一个**自动门**（CI / hook / 脚本入口）会替人跑它们。结果是 91 个测试和类型检查的全部 20 次执行都发生在我的手工调用里，累计 12.2 分钟墙钟。这条建议在四天前的复盘里已经提过一次，这是第二次。

---

## 一、交付了什么（事实基线）

### 1. 六张票，全部关闭

| 票 | 内容 | 提交 | 合并 |
| --- | --- | --- | --- |
| #19 T4 | 管理端入口与骨架 | `f586256` | `5eb5ddf` |
| #20 T5 | 医院/科室编辑与启停 | `ddf7796` | `42fe1e4` |
| #21 T7 | 管理员病历元数据视图 | `171a013` | 直接落在集成分支 |
| #22 T6 | 患者病历授权 UI | `6d46992` | `f8c5322` |
| #23 T8 | 审计日志可查询 | `9a9a87b` | 直接落在集成分支 |
| #24 T9 | 证据/运营汇总 | `576cf9b` | 直接落在集成分支 |
| 评审 | 两轴 code review 修复 | `83eaf6b` | `7aaa3a9` |

- 集成分支 `spec/15-trusted-meditrust-closure`，基线 `4285d15`，终点 `7aaa3a9`：**38 files, +4005/−146，7 个非 merge 提交**。
- 已合入 `main`（`9e4bc8b`）并推送；`git rev-list --count origin/main..main` 为 `0`。
- 但工作区**仍停在 `spec/15-trusted-meditrust-closure`**，没切回 `main`，分支也没删——下一个接手的人打开终端会看到 `HEAD=7aaa3a9` 而不是 `main`。
- **没有 PR**。原因不是遗漏：`/implement-spec` 只在「tracker 靠 PR 收口」或「用户明确要 PR」时开 PR，而本仓库靠按票关闭收口；推进期间 `gh` 未鉴权；事后 `main` 已合并，补 PR 无意义。（`gh` 已于 2026-12-12 复核时恢复鉴权为 `zhengcookie`。）

### 2. 验证是真的

| 检查 | 结果 |
| --- | --- |
| 后端全量（7 模块 `mvn -B -o test`） | **91 tests, 0 failures, 0 errors** |
| 前端类型检查（`vue-tsc -p tsconfig.app.json`） | **exit 0** |
| 真实环境联调 | 后端 8085 + MySQL + FISCO 链，管理员登录后四页逐一实测 |

四个管理页在真实数据下的表现：医院/科室字典（1 医院 + 1 科室，均为启用）、病历元数据（13 条，**无正文、无患者姓名**，存证筛选 FAILED→0 条 / EVIDENCED→12 条）、审计日志（`SENSITIVE_VIEW`/`LOGIN`，actor 脱敏为 `a****`，动作筛选生效）、运营汇总（PENDING 0 / EVIDENCED 12 / FAILED 0，成功率 100%，链 `blockNumber=64, available=true`）。清 Cookie 后访问 `/admin/hospital` 正确跳 `/login`。

### 3. 数据库迁移

两份脚本已执行并核验：`upgrade_t8_audit_log.sql`（`medical_audit_log` 8 列、4 索引、12 行）与 `upgrade_t4_admin_menu.sql`（`role_id=1` 补 15 条 `sys_role_menu`、14 个权限位）。两者均幂等，重复执行无副作用。

**但它们被执行，是因为用户问了「这一步怎么做」** —— 见第三节第 3 条。

---

## 二、代价花在哪（量化）

### 1. 会话规模

| 指标 | 值 |
| --- | --- |
| 轮次 / 步骤 | 15 turns / 409 steps |
| 子进程任务 | 203 个，累计 **21.4 分钟**墙钟 |
| `run_code` 调用 | 395 次 |
| 子代理 | 7 个（实现者 6 + 评审 2 + 探索 1，含复用） |
| 上下文压缩 | 8 次 |
| 模型空响应重试 | 10 次 |
| 主要轮次耗时 | turn1 39.4 min、turn4 29.9 min、turn5 36.0 min、turn9 42.3 min；合计约 **162 分钟** |

### 2. 手工检查是最大单项开销

| 命令 | 次数 | 耗时 |
| --- | --- | --- |
| `mvn ... test` | **13** | **9.9 分钟** |
| `npx vue-tsc ...` | **7** | **2.3 分钟** |
| `npm run lint` | **0** | — |
| `npm run type-check` | **0** | — |

前两行合计 12.2 分钟、20 次调用，每一次都由「我记得要跑」驱动。后两行是**仓库自带、我一次都没用过**的脚本——而它们各自的问题见 §3.7：一个带 `--fix`，一个只被 build 调。

### 3. 工具调用分布（前 12）

```
pwsh 204     deck_issue_get 36    ego_wait 28      read 22
list_agents 21   wait_agent 19    ego_js 18        ego_navigate 17
grep 13      ego_page_info 12     ego_snapshot 12  job_output 11
```

值得单独拎出来的三个数字：

- `deck_issue_get` **36 次**，且 `body='full'` 只回状态摘要行 —— 拿不到正文就反复重试。
- `list_agents` 21 + `wait_agent` 19，其中 **2 次超时**（240s、180s）纯属空等。
- `ego_*` 约 120 次，很大一部分耗在登录页原生 `alert` 卡死渲染进程这条死路上。

### 4. 最贵的一次工具调用

`Get-ChildItem 'D:\home' -Recurse` —— **119.9 秒**。目的是找 logback 的输出目录。它失败了两次，第三次用 `Test-Path` 定点检查才拿到答案。这不是环境的缺陷，是我的判断错误（见第五节）。

---

## 三、为什么效率是这个水平（根因）

### 1. 没有任何自动门，而这条建议已经提过一次

四天前的 `2026-12-08-issue-1-id-desync.md` 里写着：

> **应该做 6. 接通最小 guardrail** —— 哪怕只加一个 pre-commit hook 跑后端编译，也比现在零检查强。

今天实测仓库状态（2026-12-12 复核，命令见附录 A）：

| 项 | 状态 | 说明 |
| --- | --- | --- |
| `.github/` | **不存在** | 无任何 CI workflow |
| `.gitlab-ci.yml` | **不存在** | — |
| `.git/hooks/` 非模板文件 | **0** | 只有 `.sample` |
| `.gitignore` | 存在 | 上次复盘「必须做 2」已落地 |
| 后端 `*Test.java` | 14 个 | 上次复盘「必须做 1」已落地 |
| 前端 `src/**/*.spec.ts` | **0 个**，但 `package.json` 有 `test:unit` | 脚本名存实亡 |

上次复盘的四条「必须做」，两条落地了，**唯一没落地的就是 guardrail**。

代价是可量化的：91 个测试、一次类型检查，我手动跑了 20 次。任何一次遗漏都不会有任何东西提醒我。

### 2. `AGENTS.md` 没有一个字讲构建与验证

上级复盘的第 9 条建议是「`AGENTS.md` 补一条导航指针，指向这个仓库的坑」。四天后依然没补（`AGENTS.md` 仍是 25 行，只到 `## Agent skills` 为止）。于是这些事实全靠现场探测：

| 事实 | 探测成本 |
| --- | --- |
| Maven 在 `D:\tools\apache-maven-3.9.9\bin\mvn.cmd`，**不在 PATH** | 一次 21.3 秒的候选目录扫描 |
| 必须 `-o` 离线（依赖已在 2.9 GB 的 `.m2` 里） | 首次非离线尝试的等待 |
| JDK 11 在 `C:\Program Files\Java\jdk-11.0.2`，每次要设 `$env:JAVA_HOME` | **11 次 pwsh** 调用带这个前缀 |
| 前端 `tsconfig.json` 是空壳（`files: []`），裸跑 `vue-tsc` 会**假通过** | 需要知道必须带 `-p` |

这四条写进 `AGENTS.md` 只要 5 行。

更要紧的是 §2.2 的「0 次 `npm run type-check`」暴露的镜像问题：`type-check` 走 `tsconfig.vitest.json`，它 `extends ./tsconfig.app.json`（后者 `include: ["env.d.ts", "src/**/*", "src/**/*.vue"]`），**能正确检查 src**，实测 exit 0。它甚至**已经接了线**——`build:prod` / `build:stag` 都是 `run-p type-check build-only:prod`。问题不在"没接线"，在于它只接在**构建**上：没有人 build 的这一天，它一次都不会响。而我当时没有调用它，反而自己发明了等价命令 `npx vue-tsc --noEmit -p tsconfig.app.json --composite false`，还把它写进了子代理简报。**一个已经存在、也已接线、只是接错位置的检查，同样是 finding，不是重新发明。**

### 3. 迁移脚本没有落地说明，直到被问起才执行

```
HRIP_Backend_match/sql/  →  upgrade_t1_identity.sql
                            upgrade_t2_medical_model.sql
                            upgrade_t3_record_evidence.sql
                            upgrade_t4_admin_menu.sql   ← 本次新增
                            upgrade_t8_audit_log.sql    ← 本次新增
docs/ 里提到这些脚本     →  0 次（仅本文复盘提到；2026-12-12 复核仍为 0）
```

后果是具体的：T4/T8 的脚本写完后**在仓库里躺到用户主动问「这一步怎么做」**。缺表时功能不崩（审计写入被 `try/catch` 吞掉、页面空白），所以没有任何东西会报警。「部署时该跑什么」只存在于票正文和代码注释里，不存在于任何一处 agent 会读的地方。

### 4. 日志路径是 Linux 形态

`ruoyi-admin/src/main/resources/logback.xml:4` 里 `log.path=/home/ruoyi/logs`，在 Windows 上落到 `D:\home\ruoyi\logs`。为了确认这件事，我跑了那次 119.9 秒的全盘递归。

这属于「文档/配置与环境不匹配」，不是 bug，但它把一次 `Test-Path` 能解决的问题变成了两分钟。

### 5. 前端 `test:unit` 名存实亡，而 `e2e` 有测试却没接进出入口

`package.json` 有 `"test:unit": "vitest --environment jsdom"`，`src` 下 **0 个 spec/test 文件**。这个脚本现在跑起来必红。而且它缺 `--run`——即使补上测试，当 gate 跑也会挂进 watch 模式。

但准确的说法不是「前端零测试」：`ruoyi-web-vue3-ts/e2e/` 下有一个完整的 Playwright 工程（自带 `package.json`、`playwright.config.ts`、`node_modules`、`tests/record-evidence.spec.ts`、`tests/seed.ts` 和 6 张历史截图），而**根 `package.json` 里没有 `test:e2e` 入口**。于是：单测为空转，e2e 有货但没有一个人能用一个命令跑起来。

属「命令存在但坏掉」——它比没有更糟，因为它让「我们有前端测试」这句话看起来成立；而真正存在的那个测试套件，反而不在任何人的肌肉记忆里。

### 6. 工具经济性

- `deck_issue_get` **36 次**：`body='full'` 只回状态摘要行，拿不到正文，于是反复重试，而不是尽早换 `gh issue view`。
- `list_agents` 21 + `wait_agent` 19：轮询本身不贵，但**2 次超时**（240s、180s）是真金白银的空等。
- `ego_*` 约 120 次：登录页的 6 处原生 `alert` 会阻塞渲染进程，任何 `ego_js`/`ego_page_info` 都会挂住。这条死路我走了不止一次。

### 7. 仓库自带的检查，接在哪（2026-12-12 新增）

这一节是本轮核对最实质的更正：我原来以为「仓库有检查、但没有地方跑」，实际情况是**五个检查里有三个天生不能当 gate**。

| 检查 | 实际命令（`ruoyi-web-vue3-ts/package.json`） | 能当 gate 吗 |
| --- | --- | --- |
| `lint` | `eslint . --ext ... --fix --ignore-path .gitignore` | **❌ 带 `--fix`**。实测去掉 `--fix` 后跑：**31568 problems（5 errors / 31563 warnings），exit 1**，其中 31434 条是 `prettier/prettier` 报的 `Delete ␍`（CRLF）。也就是说：当 gate 用会红；当自动修复用，会把整个前端换成 LF，产出一个几千文件的 diff。 |
| `type-check` | `vue-tsc --noEmit -p tsconfig.vitest.json --composite false` | **✅ 唯一天生可当 gate 的**，实测 exit 0。但它只被 `build:prod` / `build:stag` 通过 `run-p` 调用。 |
| `test:unit` | `vitest --environment jsdom` | **❌ 缺 `--run`，且 `src` 下 0 个测试文件**。 |
| `e2e` | 无根级脚本（`e2e/` 下自成一套 Playwright 工程） | **❌ 没有入口**：有 1 个 spec，但没有一个命令能从仓库根跑它。 |
| 后端 | `mvn -B -o test`（7 模块，91 tests） | **✅ 可当 gate**，但只在我手动调用时跑过 13 次。 |

`lint` 那 5 条 error 值得单独看，因为它们暴露了扫描范围问题——**其中 3 条不在 `src` 里**：

| 位置 | 规则 | 性质 |
| --- | --- | --- |
| `e2e/tests/record-evidence.spec.ts:19` | `@typescript-eslint/no-empty-function` | 空箭头函数，一行可修 |
| `medical_code_export/02_doctor_dashboard.vue:99` | **Parsing error: Unterminated string literal** | 这个目录是导出产物、却被 git 跟踪，且**本身就是坏语法** |
| `medical_code_export/03_doctor_medical_records.vue:174` | **Parsing error: Declaration or statement expected** | 同上 |
| `src/components/Breadcrumb/index.vue:15` | `@typescript-eslint/ban-ts-comment` | 一条 `@ts-ignore`，真代码 |
| `src/view/Doctor/MedicalRecords.vue:532` | `prefer-const` | 真代码，可自动修 |

所以「接 `lint:check`」这件事的第一道坎不是 CRLF，而是**扫描范围没界定**：`eslint .` 会把 `medical_code_export/`（代码导出产物）和 `e2e/`（另一套工程）一起吸进来，其中前者的两个文件根本解析不过。合理的做法是给 `.eslintignore` 加这两处，再让 `src` 单独过关。

那 31434 条 `Delete ␍` 也不是「有人用了 CRLF」这么简单，而是一个**会自动复发的结构性冲突**：

| 环节 | 现状 | 后果 |
| --- | --- | --- |
| `git config core.autocrlf` | `true` | 检出时把 LF 转成 CRLF |
| `.gitattributes` | 只把 `*.bat` / `*.cmd` / `*.key` / `*.pem` 标为 `binary`，没有 `* text=auto` 之类的文本规则 | 其余文本文件全部走 autocrlf，工作区是 CRLF |
| `ruoyi-web-vue3-ts/.prettierrc.json` | 只设了 `printWidth` / `jsxBracketSameLine` / `htmlWhitespaceSensitivity`，**没有 `endOfLine`** | Prettier 默认 `endOfLine: "lf"`，于是它把工作区里每一个 CRLF 都判为错误 |

三者叠加的结果是：**跑一次 `--fix` 得到 LF，下一次 `git checkout` 又被 autocrlf 转回 CRLF，警告原封不动地回来。** 这不是「提交换行符就完事」，而是一条跑步机。真正的出口只有两个方向：要么让 Prettier 接受环境（`.prettierrc.json` 加 `"endOfLine": "auto"`），要么让 Git 别再转换（`.gitattributes` 加 `* text=auto eol=lf` 配合 `core.autocrlf=false`）。**先选方向，再谈接 CI**——否则 workflow 第二天又红。

推论比原文更尖锐：**这五个检查里，唯一能直接当门的是 type-check，而它恰好接在 build 上。** 只要没人 build，门就永远是开的。所以「接通 guardrail」不是「补一个从来没接过的检查」，而是「把已有检查挪到/复制到一个会自动发生的位置，并修掉另外三个不能当门的地方」。

---

## 四、建议（按严重度排序）

**建议追踪表**（不转 issue，靠本表维持时间线）：

| 建议 | 首次提出 | 现状（2026-12-12 复核） |
| --- | --- | --- |
| 接通最小 guardrail（CI） | 2026-12-08 `2026-12-08-issue-1-id-desync.md`（"应该做 6"） | **第二次提出，仍未落地**（`.github/` 不存在） |
| `AGENTS.md` 补构建与验证导航 | 2026-12-08 同一份复盘（第 9 条） | 未落地（`AGENTS.md` 25 行，无构建章节） |
| 部署/升级说明（`upgrade_t*.sql` 执行顺序） | 本次 | 未落地（`docs/` 除本文外 0 处提及） |

### 必须做

1. **接上最小 guardrail（第二次提出）**

   一个 GitHub Actions workflow 就够，但**不能照抄 `npm run lint`**——它带 `--fix`。正确形态：

   - 后端：JDK 11 + `mvn -B -o test`（7 模块全量；这是**实测过**的形态。`-pl ruoyi-system -am` 未验证过、`-am` 配 `-o` 也可能缺插件，别把没测过的写法当既定事实写进 CI）
   - 前端：新增 `lint:check`（`eslint` 去掉 `--fix`，建议再带 `--max-warnings=0`）+ `npm run type-check`
   - `test:unit` 先别进 CI：它缺 `--run`、也没有任何测试文件。等第 5 条有了结论再接。
   - 已知代价：接 `lint:check` 的第一天就会红（5 errors + 31434 条 CRLF 警告，明细见 §3.7）。顺序建议是：先给 `.eslintignore` 加上 `medical_code_export/` 与 `e2e/`（那两处的 error 跟 `src` 无关，其中两个文件本身解析不过）→ 再修 `src` 里剩下的 2 条 → 最后处理换行符，**但别指望「跑一次 `--fix`」能解决**：`core.autocrlf=true` 会在下次检出时把 CRLF 装回来（§3.7）。要么改 `.prettierrc.json` 的 `endOfLine`，要么改 `.gitattributes` 与 `core.autocrlf`，二选一。**这个方向必须先定，否则 workflow 一合入就是红的，而且是永远红。**

   这是本仓库唯一能自动发现「91 个测试有没有过」的东西。**再拖就是第三次提出同一条建议。**

2. **`AGENTS.md` 加 5 行「构建与验证」**

   只放导航，不放正文。注意示例必须是 **PowerShell**（这个仓库跑在 Windows + pwsh，原文写的 bash 形式 `JAVA_HOME="..." mvn ...` 直接抄会失败）：

   ```markdown
   ## Build & verify
   - 后端（PowerShell）：
     $env:JAVA_HOME = 'C:\Program Files\Java\jdk-11.0.2'
     & 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -B -o test
     # Maven 不在 PATH；-o = 离线，依赖已在 .m2。
     # JAVA_HOME 截至 2026-12-12 已在环境里设好，但别假设它一直在。
   - 前端：
     cd ruoyi-web-vue3-ts; npm run type-check
     # type-check 走 tsconfig.vitest.json（extends app，覆盖 src/**/*），实测 exit 0。
     # 裸跑 vue-tsc 会因 tsconfig.json 的 "files": [] 假通过。
     # lint 脚本带 --fix，不要当检查用；检查请用 eslint 去掉 --fix。
   ```

### 应该做

3. **补一份部署/升级说明**：5 份 `upgrade_t*.sql` 的执行顺序、幂等性、对账查询写进 `docs/`，`AGENTS.md` 加一行指针。这次的 T4/T8 脚本写完后一直躺在仓库里，直到用户主动问「这一步怎么做」才被执行，就是这个缺口。
4. **`log.path` 改成可配置**（带默认值），或在文档里写死 Windows 落点 `D:\home\ruoyi\logs`。
5. **前端 `test:unit` 做决定**：删掉脚本，或补 `--run` + 一条真实测试，再考虑接进 CI。与它相邻的 `e2e/` 也要做决定：给根 `package.json` 加一个 `test:e2e` 转发到 `e2e/`，或明确写进 `AGENTS.md`「e2e 需 cd 进 `e2e/` 单独装依赖」。现在这个测试套件**存在但不可发现**。
6. **`lint` 脚本拆成两个 + 界定扫描范围 + 定下换行符方向**：`lint`（带 `--fix`，给人用）与 `lint:check`（不带，给 CI 用）；`.eslintignore` 排除 `medical_code_export/`（代码导出产物、含解析不过的 `.vue`）与 `e2e/`（独立工程）；换行符二选一——`.prettierrc.json` 加 `"endOfLine": "auto"`，或 `.gitattributes` 加 `* text=auto eol=lf` 并把 `core.autocrlf` 设为 `false`。不先做这个，第 1 条的 workflow 一上线就红，而且会一直红。
7. **处理 `medical_code_export/` 这个目录**：它被 git 跟踪、里面有两个 `.vue` 文件语法就是坏的（eslint 报 Parsing error）。它既不是源码也不是文档，建议移出仓库或改写进 `docs/`——现在它唯一的作用是让任何全仓 lint/扫描都失败。

### 建议做

8. **`AGENTS.md:25` 补 `(created lazily)`** —— `docs/agents/domain.md` 已明确 `GLOSSARY.md` / `docs/adr/` 是惰性创建、静默略过，但那行读起来像「已存在」。2026-12-12 复核：`GLOSSARY.md`、`GLOSSARY-MAP.md`、`docs/adr/` 三者均**不存在**，符合惰性创建的设计。
9. **修 `src/view/Login.vue` 的 6 处原生 `alert`**（既有 bug，非本次引入；该文件被 `router/index.ts:15` 真实挂载，不是死代码）。它直接卡死了本次联调的浏览器自动化，也会卡死任何未来做 UI 验证的人。

---

## 五、这次复盘暴露的我自己的问题

诚实记录，不粉饰。只写别处没量化过的：

1. **过度断言。** 此前我说「`AGENTS.md` 指向不存在的文件」，理由不准确：`docs/agents/domain.md` 早就声明了这两个文件惰性创建、缺失时静默略过。结论（措辞该修）对，论证错了。本轮同类错误又犯了一次：原文说「类型检查没接线」，实际它接在 build 上（§3.7）——**两次都是"我看着像没接"就下了结论，没去读 `package.json`。**

2. **119.9 秒的全盘递归是我的锅。** 不是环境缺信息，是我明知「递归大目录会超时」还去扫，而 `Test-Path` 定点检查就够了。这个陷阱我此前在别处记过，还是踩了。

3. **重造检查而不读仓库自带命令。** `npm run type-check` 就在那里，我一次没调，自己发明了等价命令还推广给子代理。→ 已在 §3.2 量化，此处只作指针。

---

## 六、一句话总结

> 这次交付的东西是真的、验证也是真的，但它能成立，靠的是 20 次「我记得要跑」——而四天前那份复盘已经把「接通最小 guardrail」写在"应该做"第一条了。**检查存在、也接了线，但接在 build 上而不是任何自动门上；一个接在没人按的开关上的检查，和一个没接线的检查，对下一个 agent 是一回事。**

---

## 附录 A：复核记录（2026-12-12）

本轮修改的每条事实都用命令重新验过，别人可以重跑：

| 断言 | 复核方式 | 结果 |
| --- | --- | --- |
| 无 CI | `Test-Path .github` | `False`；根目录无 `gitlab/travis/jenkins/azure/*.yml` |
| hooks 仅模板 | `.git/hooks` 下过滤 `*.sample` | 0 个 |
| 前端单测 0 个文件 | `Get-ChildItem src -Recurse -Include *.spec.ts,*.test.ts` | 0 |
| `test:unit` 空转且缺 `--run` | 读 `package.json` scripts | `vitest --environment jsdom` |
| 根无 `test:e2e` 入口 | 同上 | 无该键；`e2e/package.json` + `playwright.config.ts` 独立存在，`e2e/tests/record-evidence.spec.ts` 1 个 spec |
| `lint` 带 `--fix` | 同上 | `eslint . --ext ... --fix --ignore-path .gitignore` |
| `lint` 当 gate 会红 | `npx eslint . --ext .vue,.js,.ts --ignore-path .gitignore`（去掉 `--fix`） | **exit 1，31568 problems（5 errors / 31563 warnings）**；31434 条可自动修复，绝大多数是 `prettier/prettier` 的 `Delete ␍`（CRLF） |
| 5 条 error 中 3 条在 `src` 外 | 同上加 `--quiet` | `e2e/tests/record-evidence.spec.ts:19`（no-empty-function）、`medical_code_export/02_doctor_dashboard.vue:99` 与 `03_doctor_medical_records.vue:174`（**Parsing error**）；`src` 内 2 条：`Breadcrumb/index.vue:15` ban-ts-comment、`view/Doctor/MedicalRecords.vue:532` prefer-const |
| `medical_code_export/` 被跟踪且语法坏 | `git ls-files ruoyi-web-vue3-ts/medical_code_export` | 已跟踪（`.ts`/`.txt`/`.vue` 混编），其中两个 `.vue` 解析失败 |
| CRLF 冲突是结构性的 | `git config --get core.autocrlf`；读 `.gitattributes`；读 `ruoyi-web-vue3-ts/.prettierrc.json` | `true`；`.gitattributes` 只把 `*.bat`/`*.cmd`/`*.key`/`*.pem` 标为 binary、无文本规则；`prettierrc` 无 `endOfLine`（默认 `lf`）→ 检出 CRLF、Prettier 判 LF，`--fix` 下次检出即回滚 |
| `type-check` 已接入 build | `package.json` | `build:prod` / `build:stag` → `run-p type-check build-only:prod` |
| `type-check` 覆盖 src 且通过 | `npm run type-check` | **exit 0**；`tsconfig.vitest.json` extends `tsconfig.app.json`（`include: ["env.d.ts","src/**/*","src/**/*.vue"]`） |
| 裸 `vue-tsc` 假通过 | 读 `tsconfig.json` | `"files": []`（只有 references） |
| logback 落点 | 读 `logback.xml:4` | `<property name="log.path" value="/home/ruoyi/logs" />` |
| 登录页 6 处 `alert` 且是活代码 | `Select-String src/view/Login.vue -Pattern '\balert\('`；`router/index.ts:15` | 6 处；`() => import('../view/Login.vue')` 真实挂载（`src/views/login/login.vue` 是另一份 0 alert 的文件，非本 bug 来源） |
| `main` 已含合并并同步 | `git log --oneline -1 9e4bc8b`；`git rev-list --count origin/main..main` | 存在 / `0` |
| 工作区仍在特性分支 | `git rev-parse --abbrev-ref HEAD` | `spec/15-trusted-meditrust-closure`（`7aaa3a9`） |
| 两份 `upgrade_t*` 已存在 | `Get-ChildItem HRIP_Backend_match/sql` | `upgrade_t4_admin_menu.sql`、`upgrade_t8_audit_log.sql` 均在 |
| `docs/` 未提及迁移脚本 | `Select-String docs -Recurse -Pattern upgrade_t` | 仅本文 |
| 后端 14 个测试类 | `Get-ChildItem -Filter *Test.java` | 14 |
| `GLOSSARY.md` / `docs/adr/` | `Test-Path` | 均不存在（符合惰性创建） |
| `gh` 鉴权状态 | `gh auth status` | 已登录 `zhengcookie` |
| 工具链路径 | `Test-Path` | `mvn.cmd` 与 `jdk-11.0.2` 均存在；`JAVA_HOME` 当前已设为该 JDK |

## 附录 B：落地记录（2026-12-12 晚）

建议 1 从"第二次提出"变成"已接线"的实际动作：

| 动作 | 落点 | 结果 |
| --- | --- | --- |
| 接上门禁 | `.github/workflows/ci.yml`（新增） | 后端 `mvn test`（91 用例）、前端 `lint:check` / `type-check` / `test`；push `main` 与 PR 触发 |
| 让 lint 能当门禁 | `package.json` 新增 `lint:check`（不带 `--fix`）与 `test`（`vitest run --passWithNoTests`） | 原 `lint` 保留 `--fix`，给开发自用 |
| 换行符方向二选一 | `.prettierrc.json` 加 `"endOfLine": "auto"` | 选 A：不动 `.gitattributes`、不做全库 renormalize，避免 3 万行级 diff |
| 清掉 5 个 error | `Breadcrumb/index.vue`、`Doctor/MedicalRecords.vue`、`e2e/tests/record-evidence.spec.ts`；`medical_code_export/**` 走 `eslintrc` 的 `ignorePatterns` 排除 | lint error 5 → 0 |
| 一次性格式归一 | `npm run lint`（`--fix`） | 全量问题 31568 → 5811（改 `endOfLine` 后）→ **109 warnings / 0 errors** |
| 限定单测范围 | 新增 `vitest.config.ts`，`include: ["src/**/*.{test,spec}.{js,ts,jsx,tsx}"]` | 见"新发现 2" |

复核时未预见、随本次一并修掉的三处：

1. `Breadcrumb/index.vue:15` 的 `// @ts-ignore` 是**承重**的：删掉后 `type-check` 立刻报 `TS2305: Module '"vue-router"' has no exported member 'useRoute'`。根因是 `src/vue-router.d.ts` 里 `declare module "vue-router"` 重声明了 `RouteLocationRaw` / `RouteRecordName`，把 value 导出遮蔽了。已改成带说明的 `@ts-expect-error`，类型遮蔽本身留作后续单独处理（不属本轮）。
2. `vitest` 默认 `include` 会把 `e2e/tests/*.spec.ts`（Playwright 用例）当单元测试跑，直接 `Test Files 1 failed`。**这恰好是本文"检查存在但没接进门禁"的又一实例：`test:unit` 从来没有真正可用过。**
3. `npm ci` 因 `@vitejs/plugin-vue@3` 声明 `peer vite@^3` 而 `ERESOLVE` 失败，门禁里用 `npm ci --legacy-peer-deps`；正解是把插件升到 `^4`，单列后续项。

仍未做（不假装已做）：

- ~~CI 尚未真实跑过~~ → **已闭环**：首跑通过，后端单测 1m34s、前端门禁 43s（run `48968213480`，push `6dddb91`）。
- `e2e/` 不在门禁内（需要同时拉起后端 + 前端 + MySQL + FISCO-BCOS，属独立议题）。
- §4 里的 `alert`、logback 硬编码路径、`taffy T?`、迁移脚本无登记等其余建议均未动。

## 附录 C：Dependabot 接入记录（2026-12-12）

目的：别让依赖继续停在旧版本上（后端 Spring Boot 2.5.15、Java target 1.8；前端 `vue@3.3` / `vite@4`），
同时让升级 PR 有门禁兜底——也就是附录 B 那条 CI 的直接收益。

| 项 | 状态 | 怎么核的 |
| --- | --- | --- |
| Dependabot alerts | 已开启 | `gh api repos/zhengcookie/Ruoyi-MediTrust/vulnerability-alerts -i` → `204 No Content` |
| Dependabot security updates | 已开启 | `gh api .../automated-security-fixes` → `{"enabled":true,"paused":false}` |
| 版本更新配置 | `.github/dependabot.yml`（新增） | `js-yaml` 解析通过；4 个生态：`maven /HRIP_Backend_match`、`npm /ruoyi-web-vue3-ts`、`npm /ruoyi-web-vue3-ts/e2e`（独立 lockfile）、`github-actions /` |

几个刻意为之的点：

- **安全更新与版本更新是两套机制**：安全更新由仓库设置驱动（已用 `gh api` 打开），版本更新才读 `dependabot.yml`。这条写在配置文件首行注释里，免得后人以为改 yml 就能开安全更新。
- **三处 `ignore` 有原因**：`vite` 与 `@vitejs/plugin-vue` 的大版本（peer 冲突，必须成对升，见附录 B 新发现 3）、`typescript` 大版本（要等 `vue-tsc@0.38` 跟上）。
- **节奏**：每周一 09:00（Asia/Shanghai），每生态最多 5 个 PR，PR 自动跑附录 B 的 CI。

未验证（不假装已做）：

- ~~首次版本更新 PR 要等下个周一才会出现~~ → **已证伪**：配置推上去约 3 分钟后，Dependabot 就开了 PR，说明配置文件被接受，不必等周一。几分钟内一共开了 9 个（见下表）。
- **"两份 lockfile"只对了一半，这里更正一次**：开启告警后的首轮 100+ 条 open 告警（分页上限，实际可能更多）**全部挂在 `ruoyi-web-vue3-ts/pnpm-lock.yaml`** 上；该文件自 2025-07-04 起没动过，仓库里没有任何脚本 / workflow / 文档使用 pnpm，CI 用的是 `package-lock.json`（432 KB，pnpm 那份只有 204 KB）。于是删掉了 `pnpm-lock.yaml`，以为告警会消失——**重扫后告警一条没少**，还是 100 条（上限），manifest 全部变成 `package-lock.json`，严重度 6 critical / 46 high / 44 medium / 4 low。结论修正为：删 pnpm 那份的价值是**去掉一份没人用的假依赖树、单一事实来源**，不是降数字；真实依赖树本身就烂到这个程度，得靠逐个升级解决。
- **首轮 PR 战果**（门禁第一次在别人的 PR 上起作用）：

| PR | 内容 | CI |
| --- | --- | --- |
| #25 | Actions 分组升级（3 个 action） | 绿 |
| #26 | `maven-war-plugin` 3.1.0→3.5.1 | 绿 |
| #27 | `pagehelper-spring-boot-starter` 1.4.7→**4.1.1** | **红** → 已定位根因并关闭（见下） |
| #28 | `velocity-engine-core` 2.3→2.5 | 绿 |
| #29 | `fastjson2` 2.0.43→2.0.66 | 绿 |
| #30 | `junit-jupiter` 5.7.2→**6.1.3** | 绿，且核过日志：`Tests run: 91, Failures: 0`（没静默跳过） |
| #31–#33 | `lodash-es` / `minimatch` / `postcss-selector-parser` | 绿 / 进行中 |

  `open-pull-requests-limit: 5` 也确实生效了（maven 停在 5 个、npm 3 个、actions 1 个）。
- **#27 的根因不是"大版本随便就坏"，是拉进了另一条技术栈**：`pagehelper-spring-boot-starter:4.1.1` 会带入 `mybatis-spring:4.0.0`，后者的 class 文件是 Java 17 编译的，本仓（Java 8 target / CI JDK 11）在编译 `ruoyi-framework` 时就报 `bad class file: .../mybatis-spring-4.0.0.jar` 与 `cannot access org.mybatis.spring.annotation.MapperScan`（run `48969013306`）。注意顺序：91 个测试是先跑完的，崩在后续模块编译——**只看"测试通过"会漏判**。处理：`dependabot.yml` 对该 artifact 的 major 加 `ignore` 并写明原因，PR #27 已带说明关闭；升 4.x 的前置条件是整仓迁 Spring Boot 3 + Java 17。
- **安全更新会绕过 `ignore`，#36 就是实例**：`ignore` 里的 `vite` 大版本只拦「版本更新」；该告警触发的是 security update，于是又开了一个 `vite 4.5.13→8.4.2` + `@vitejs/plugin-vue 3.2.0→6.1.1` + `vitest 0.18.1→5.1.2` 的四连跳 PR（#36）。**这条门禁里 lint + type-check + test 全绿，但它一个都没覆盖打包器本身。**
- 于是本地在 PR 分支上实测了一次：`npm ci --legacy-peer-deps` 50s、`npm run build-only:prod` **13s 通过**（vite v8.4.2，`✓ built in 9.91s`）——说明 #36 至少能打包，不是假绿。但这不改变"四连跳要人工烟测"的结论（vue 仍是 3.3，peer 是靠 `--legacy-peer-deps` 硬过的）。
- 顺手补掉这个洞：`.github/workflows/ci.yml` 前端 job 加了 `npm run build-only:prod`（只跑 `vite build`，不重复 type-check）。理由就是 #36——打包器大版本升级，只有 build 能证伪，而它只要 13s。
- **教训**：跨大版本别看 CI 绿就合。#30 之所以绿，是因为测试真跑了 91 个（换更高 JDK 要求的版本在本仓 Java 11 上可能直接 `UnsupportedClassVersionError`）；#27 已经证明大版本会破坏。合并前先读 PR 说明、必要时跑一遍本地 `mvn test`。

### 首轮的 3 条红 PR（已定位，不是"随机失败"）

| PR | 依赖变化 | 失败点 | 根因 | 处置建议 |
| --- | --- | --- | --- | --- |
| #39 | `axios` 1.8.4→1.20.0 | `type-check`：`src/utils/request.ts(212,7) TS2322` `Promise<AxiosResponseResult<…>>` 不能赋给 `Promise<ResponseData<T>>` | axios 新版类型签名变了 | 改 `request.ts` 那处封装返回值；一行级改动 |
| #40 | `tinypool` + `vitest` | `npm run test`：`ERR_PACKAGE_PATH_NOT_EXPORTED: './module-runner' not defined by "exports" in vite/package.json` | vitest 新版本要求 vite ≥5，而本仓 vite 还是 4 | **必须与 #36（vite 8）成对合**，单独升必红 |
| #42 | `@vue/server-renderer` + `vue` | `type-check`：大量 `TS7026 JSX.IntrinsicElements 不存在` | `vue-tsc@0.38` 太老，配不上新 vue 的 JSX 类型 | 升 vue 时同步升 `vue-tsc`（会牵动 type-check 那一串历史 `@ts-expect-error`，需单独立项） |

其余 15 条（#25/#26/#28/#29/#30/#31/#32/#33/#34/#35/#36/#37/#38/#41/#43）门禁全绿，可按依赖树分批合。
**注意 `open-pull-requests-limit: 5` 只管版本更新**——security updates 不受这个上限约束，于是短时间堆到 18 个 open PR；这是预期行为，不是配置没生效。

### 批量合并结果（同日，28 个）

一轮把门禁全绿的都合了：先 maven + actions 一批（`#26` `#28` `#29` `#30` `#25`），
再 npm 一批（`#31`–`#35` `#38` `#41` `#43` `#46`–`#49` `#53`–`#55` `#57` `#44` `#50` `#51` `#52` `#59`），
最后是 `#36`（vite 8 / plugin-vue 6 / vitest 5）与 `#39`（axios）。

- `#37`（mockito 4.5.1→5.2.0）是 dependabot 自己关的，理由 "these dependencies are no longer updatable"——前几批合并后它的目标版本已经不再需要单独升。
- `#58`（esbuild+vite+vitest）与 `#40`（tinypool+vitest）都是 **#36 合入后被 dependabot 关掉的**。这反过来印证了附录 C 早先的判断：vitest 必须与 vite 成对升，单独升必红。
- `#39` 的做法值得记一笔：不是"降回去"，而是在 PR 分支上补了一个类型断言提交（`src/utils/request.ts` 的 `requestT` / `request`，注释写明"拦截器已 return response.data，运行时就是 ResponseData"），本地先把 type-check(9s)/lint(0 error)/test/build(18.9s) 四项跑过，再合。
- **合并后 main 的合并验证**（run `48971939931`）：后端 91 tests 全过，前端四项全过，`生产构建` **3.25s**——上一版 vite 4 时是 13.82s，vite 8 顺带快了约 4 倍。
- 合并策略上的经验：这些 PR 大多只改 `package-lock.json` / 根 `pom.xml`，**改不同块的内容通常能干净合入**，只有撞到同一段才冲突（`#37`、`#36` 各撞了一次，`@dependabot rebase` 即可解决大半）。

### 剩下的 3 个（等决定，不擅自合）

| PR | 变化 | 现状 | 为什么压着 |
| --- | --- | --- | --- |
| `#45` | `echarts` 5.6.0→6.1.0 | 门禁全绿 | 大版本，图表在运行时的行为门禁测不到；本仓又没有 e2e，合了只能靠人眼 |
| `#56` | `poi-ooxml` 4.1.2→5.4.0 | 门禁全绿 | 同上，Excel 导出是真实业务路径，后端单测没覆盖导出 |
| `#42` | `@vue/server-renderer` + `vue` | 红（`TS7026 JSX.IntrinsicElements` 大片） | 根因是 `vue-tsc@0.38` 配不上新 vue；升 vue 必须连 `vue-tsc` 一起升，会牵动 `Breadcrumb` 那串历史 `@ts-expect-error`，属独立立项 |

**更新（同日 20:2x）**：`#56` 按上表判断补了测试后已合入，见下节；剩 `#45`、`#42`。

### #56：poi 5.4 的隐性断裂，绿门禁拦不住

门禁全绿，但补了一个导出测试后发现真实运行时会崩：

```
java.lang.NoSuchMethodError:
  org.apache.commons.io.input.BoundedInputStream$Builder
  org.apache.commons.io.input.BoundedInputStream.builder()
```

- 根因：poi **5.4.0** 的 Excel 导出走 `BoundedInputStream.builder()`，该 API **commons-io 2.16 才引入**；本仓 `commons.io.version` 当时是 2.13.0（main 上后来被 #59 抬到 2.14.0，仍低于下限）。这类"上游库自己升了、但它的下限依赖被 BOM 压着"的情况，编译和单测都发现不了。
- 补的测试：`ruoyi-common/src/test/java/com/ruoyi/common/utils/poi/ExcelExportImportTest.java` —— 用 `MockHttpServletResponse` 走真实导出路径（`exportExcel(response, list, sheetName)`），校验响应体前两字节是 `PK`（xlsx 是 zip）、表头有「字典标签」，再用 `importExcel(InputStream)` 回读比对两行数据。
- 配套改动：`ruoyi-common` 加 `junit-jupiter` + `spring-test`（test 作用域）；`commons.io.version` 2.13.0 → **2.18.0**（注释写明 2.16 才有的 API）。
- 本地证据：`mvn -pl ruoyi-system -am test`（JDK 17）→ `Tests run: 91, Failures: 0`，其中包含新测试；PR CI run `48973718328` 两项全绿后 squash 合入（`2d2c04f`）。
- **教训**：升一个库之前先问一句"它的**运行时下限**变了吗"——BOM 里给的是上限/推荐值，不是该库要求的最低值；遇到 `NoSuchMethodError` 优先查 `dependency:tree`，而不是怀疑自己的代码。
- 顺带一个数字：PR 批量合入后，default branch 的 Dependabot 告警从"100 条（分页上限）"降到 **25 条（10 high / 15 moderate）**——之前的 100 有上限截断，现在这个才是收敛后的真值。

### 收口（同日 20:35）：3 个压着的都有自己的结论了

| PR | 结论 | 证据 |
| --- | --- | --- |
| `#56` poi 5.4 | **已合**（`2d2c04f`） | 补导出测试后暴露 commons-io 下限断裂，`commons.io.version` 抬到 2.18.0；本地 `mvn -pl ruoyi-system -am test` 91 tests 全过 |
| `#45` echarts 6.1 | **已合**（`1c9c1ab`） | 本地 vite dev + 浏览器实跑：首页 5 个图表 canvas 全部渲染（折线/柱状/饼图/柱+折混合），无 vite error overlay；四门禁本地复跑：type-check 10.6s、lint 0 error/109 warnings、test 0 用例、build 23.3s |
| `#42` vue 3.5 | **关闭，转 issue #60 立项** | 根因 `vue-tsc@0.38` 配不上 vue 3.5，升 vue 必须连 `vue-tsc@2.x` + `TypeScript 5.6` 一起升，并重新判断 `Breadcrumb/index.vue:15` 那条历史 `@ts-expect-error` |

#45 的烟测做法值得记：`/` 路由本来是 `redirect: "/login"`，而后端本地没起（8085 拒连），所以临时把 `/` 指向 `src/views/index.vue` 这一个组件跑（只改本地工作树、测完 `git checkout` 还原，没进 PR）。判断标准不是"看起来对"，而是 `document.querySelectorAll('canvas').length === 5` 且每个 canvas 尺寸非 0，再用截图复核图形语义。

**收口状态：dependabot 的 open PR 归零。** 25 条告警（10 high / 15 moderate）里剩下的都不是"自动升级能解"的，归到 issue 跟踪。
