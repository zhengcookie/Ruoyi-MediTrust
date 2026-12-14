# Vue 3.3 → 3.5 工具链升级与类型债清理（核实/研究笔记）

> 对应 issue #60「升级 vue 3.3 → 3.5：需同时升 vue-tsc 与 TypeScript，先还类型债」；来源 Dependabot PR #42（已关闭，转 #60 跟踪）。
> 既有复盘：`docs/retro/2026-12-12-spec-15-rollout.md` 附录 B（Breadcrumb `@ts-expect-error` 承重、CI/lint/换行符）与附录 C（PR #42 根因 vue-tsc 0.38、dependabot ignore、#36 vite8 四连跳与 `--legacy-peer-deps`、跨大版本需人工烟测）。本笔记不重复复盘，只补 2026-12-14 仓内实测 + 前瞻版本兼容矩阵 + 类型债根因/实施顺序。
> 调研日期：2026-12-14。方法：仓内文件直读、已装 `node_modules` 版本直读、本地基线 type-check、npm registry `npm view` 权威 peer/依赖元数据。**未实际执行依赖升级**（实施留待专门分支/会话）。
> 标注：**[代码事实]** 读本仓文件/命令实测；**[官方支持]** npm registry 包元数据；**[待升级后实测]** 需在 vue-tsc 2.x + vue 3.5 落地后才能最终确认的判断。

---

## 0. 结论速览

| # | 问题 | 结论 | 性质 |
|---|---|---|---|
| 1 | `@vue/server-renderer` 是直接依赖还是 vue 附属 | **附属**。`ruoyi-web-vue3-ts/package.json` 两个 dependencies 块都没列它；它是 `vue` 的内部依赖，vue 3.5.47 的 dependencies 把 `@vue/server-renderer`（及 `@vue/shared`、`@vue/runtime-dom`、`@vue/compiler-dom`、`@vue/compiler-sfc`）锁在**同一精确版本 3.5.47**。升 `vue` 即自动带过，不要单独装、不要只升一半 | [代码事实]+[官方支持] |
| 2 | 目标版本集 | vue `~3.5.47`（本次 registry 返回的最新 3.5.x = 3.5.47，即 PR #42 目标）；vue-tsc `^2.2.12`（registry 返回的最新 2.x）；typescript `~5.6`（5.x 最新返回 5.9.3；vue-tsc 2.2.12 peer 硬下限仅 `typescript>=5.0.0`，票面“需 5.6”偏保守，但 5.6+ 更易清旧 deprecation）；server-renderer 随 vue 自动 3.5.47 | [官方支持] |
| 3 | pinia / vue-router / element-plus 要跟大版本吗 | **都不需要**，且实际安装已比票面新（package.json 下限旧）：element-plus 2.9.7、pinia 2.3.1、vue-router 4.5.0。element-plus 2.9.7 与 vue-router 4.5.0 的 peer 都是 vue `^3.2.0`（含 3.5）。**pinia 2.3.1 的 vue 3 线 peer 要求 vue ≥3.5.11**（range 为 `^2.7.0` 或 `^3.5.11` 两支）；当前 vue 3.3.13 本是未满足 peer，靠 `--legacy-peer-deps` 压着，升 vue 到 3.5.47 后反而满足 | [官方支持]+[代码事实] |
| 4 | 升级前 type-check 绿吗；Breadcrumb suppress 能删吗 | 基线 `npm run type-check`（vue-tsc 0.38.9，`-p tsconfig.vitest.json`）**exit 0**。反证 `src/components/Breadcrumb/index.vue:15` 的 `@ts-expect-error` 当前**正在压制一个真实错误**（若下一行无错，TS 会报 TS2578 未使用指令）；复盘附录 B 实测删掉它会报 `TS2305: Module '"vue-router"' has no exported member 'useRoute'`。**不要在修根因前单独删 suppress** | [代码事实]+复盘 |
| 5 | Breadcrumb / vue-router 类型债根因 | 仓内有**两份** vue-router 声明：`src/vue-router.d.ts` 是模块增补（顶层 `import "vue-router"`，但 18–19 行重声明了 type alias `RouteLocationRaw`/`RouteRecordName`，type alias 不能 declaration merging）；`src/router/vue-router.d.ts` **无顶层 import/export，是 ambient module definition**，把 vue-router 粗定义成只有 `createRouter`/`createWebHistory`/`RouteRecordRaw` 且多为 `any`，不含 `useRoute`/`useRouter`。两者并存，后者是 “no exported member useRoute” 遮蔽的更强嫌疑；确切机制需升级后做受控删除实验，不能只靠读断定（复盘第五节有“看着像没接就下结论”的过度断言教训） | [代码事实]+[待升级后实测] |
| 6 | 本地 node_modules 与 package.json 不一致 | package.json 已声明 vite `^8.4.2`、`@vitejs/plugin-vue` `^6.1.1`、vitest `^5.1.2`（PR #36 已合 main），但当前 `node_modules` 实装 vite **4.5.13**、plugin-vue **3.2.0**、vitest **0.18.1**——是 #36 合并前的旧依赖树，pull 后未重装。type-check 只用 vue-tsc/TS（这两个仍是旧版且与 package.json 一致），故基线 exit 0 有效；但 build/dev/test 会吃到旧打包器，烟测前必须先同步依赖 | [代码事实] |
| 7 | “全仓唯一 echarts 使用点”不准确 | 真正 import/init echarts 的有 3 处：`src/views/index.vue:170`（首页 5 图）、`src/views/monitor/cache/index.vue:150`（2 图）、`src/view/Doctor/index.vue:47`（2 图）。`src/view/Patient/PersonalInformation.vue:192`、`src/view/Doctor/DoctorInfo.vue:190` 只是 CSS `.echarts` 类名，非用法。烟测仍以 `src/views/index.vue` 为主，但别写“唯一” | [代码事实] |

**给实施的一句话**：版本兼容面比票面预想的小——runtime 库（pinia/vue-router/element-plus）实际已在 vue 3.5 兼容线上，`@vue/server-renderer` 随 vue 锁版本；真正的活是「先把陈旧 node_modules 同步到 lockfile → 升 vue / vue-tsc / typescript 三个包 → 在新工具链上重过 type-check 并按错误清理，核心是两份 vue-router.d.ts 的模块增补/ambient 遮蔽与 Breadcrumb 那条 suppress」，不是业务代码大改。

---

## 1. 2026-12-14 仓内实测

### 1.1 package.json 声明 vs node_modules 实装（`ruoyi-web-vue3-ts/`）

| 包 | package.json 声明 | node_modules 实装 | 备注 |
|---|---|---|---|
| vue | `~3.3.4` | 3.3.13 | |
| @vue/server-renderer | 未列（vue 附属） | 3.3.13 | vue 内部依赖，随 vue 锁同版本 |
| vue-tsc | `^0.38.9` | 0.38.9 | 待升 2.x |
| typescript | `~5.0.4` | 5.0.4 | 待升 5.6+ |
| element-plus | `^2.4.4` | 2.9.7 | 已在新线，peer 兼容 vue 3.5 |
| pinia | `^2.0.29` | 2.3.1 | 已在新线；vue 3 线 peer 要 ≥3.5.11 |
| vue-router | `^4.2.4` | 4.5.0 | 已在新线，peer 兼容 vue 3.5 |
| vite | `^8.4.2` | **4.5.13** | node_modules 陈旧（PR #36 前） |
| @vitejs/plugin-vue | `^6.1.1` | **3.2.0** | 同上 |
| vitest | `^5.1.2` | **0.18.1** | 同上 |

git：分支 `main`，工作区仅若干未跟踪本地文件（`docs/research/fisco-user-held-keys.md`、`docs/technical-proposal.md`、`run-backend.bat`、`to-questionnaire-competition-ai-demo.md`、一个 .docx），无已修改的跟踪文件，可安全开分支。`docs/research/` 下另有 `local-llm-medical-qa.md`、`medical-data-compliance.md` 两份已跟踪笔记；本笔记与 fisco 那份一样是本地未跟踪新文件，循同一目录约定，不擅自提交。

### 1.2 基线 type-check

`ruoyi-web-vue3-ts` 下 `npm run type-check`（= `vue-tsc --noEmit -p tsconfig.vitest.json --composite false`）→ **exit 0**。

含义：升级前 vue 3.3.13 + vue-tsc 0.38.9 + TS 5.0.4 旧工具链类型检查是绿的；`src/components/Breadcrumb/index.vue:15` 的 `// @ts-expect-error`（压在第 17 行 `import { useRoute, useRouter } from "vue-router";` 上方）当前确实在压制一个真实错误——若下一行无错，TS 会报 TS2578 “Unused '@ts-expect-error' directive”，exit 0 反证它承重。复盘附录 B 记录：删掉该 suppress 会立刻 `TS2305: Module '"vue-router"' has no exported member 'useRoute'`。

---

## 2. npm registry 权威兼容矩阵（`npm view`，2026-12-14）

| 查询 | 返回 |
|---|---|
| `npm view vue@3.5 version` | 3.5.0 … **3.5.47**（最新 3.5.x；PR #42 目标即 3.5.47） |
| vue 3.5.x peerDependencies | `{ "typescript": "*" }` |
| `npm view vue@3.5 dependencies` | 每个稳定 3.5.x 把 `@vue/server-renderer`、`@vue/shared`、`@vue/runtime-dom`、`@vue/compiler-dom`、`@vue/compiler-sfc` 锁到**同一精确版本**（3.5.47 对应全为 3.5.47） |
| `npm view vue-tsc@2 version` | 2.0.0 … **2.2.12**（本次返回的最新 2.x） |
| vue-tsc peerDependencies | 2.0.0–2.0.21 为 `typescript:"*"`；**2.0.24 起 `typescript: ">=5.0.0"`**（2.2.12 同） |
| `npm view typescript@5 version` | 5.0.2 … 5.9.3；含 5.6.2/5.6.3、5.7.2/5.7.3、5.8.2/5.8.3、5.9.2/5.9.3 |
| `npm view element-plus@2.9.7 peerDependencies` | `{ "vue": "^3.2.0" }` |
| `npm view pinia@2.3.1 peerDependencies` | vue 两支 range：`^2.7.0` 或 `^3.5.11`（OR）；另有 `typescript >=4.4.4`。原文 `"vue": "^2.7.0 || ^3.5.11"` |
| `npm view vue-router@4.5.0 peerDependencies` | `{ "vue": "^3.2.0" }` |

要点：
- **@vue/server-renderer 不用单独升**：它是 vue 的内部锁版本依赖。PR #42 标题里的 “@vue/server-renderer + vue” 是 dependabot 同时看到传递依赖与 vue 的更新；正确动作是把 `vue` 升到 3.5.47，server-renderer 自动同版本。package.json 本就没有 @vue/server-renderer 直接依赖（票面已知点 4 的答案）。
- **pinia 最容易误判**：票面写 pinia 2.0.29、担心 peer 兼容；实际 lock/已装是 2.3.1，其 peerDependencies 原文为 `{"typescript":">=4.4.4","vue":"^2.7.0 || ^3.5.11"}`。即 vue 3 线要求 `>=3.5.11 <4`，当前 vue 3.3.13 不满足（3.3.13 < 3.5.11），只是仓库用 `npm ci --legacy-peer-deps`（复盘附录 B/C）忽略了 peer 冲突。升 vue 到 3.5.47 后该 peer 自然满足；不需要再升 pinia 大版本。
- vue-router 4.5.0、element-plus 2.9.7 的 peer 都是 `vue ^3.2.0`，3.5.x 在范围内；无强制大版本跟进。若 element-plus 升级后其类型与 vue 3.5 有摩擦，可在 2.x 内再跟进，但不是前置。

---

## 3. 类型债核心：两份 vue-router 声明与 Breadcrumb suppress

相关文件与行：
- `ruoyi-web-vue3-ts/src/components/Breadcrumb/index.vue:14-17`
  - 14：`import type { RouteLocationRaw, RouteMeta } from "vue-router";`
  - 15–16：`// @ts-expect-error: src/vue-router.d.ts 的模块增补重声明了 RouteLocationRaw，导致 vue-router 的 value 导出被遮蔽；运行时存在，仅类型层报错。`
  - 17：`import { useRoute, useRouter } from "vue-router";`
- `ruoyi-web-vue3-ts/src/vue-router.d.ts`（20 行，**模块增补**）
  - 2：`import "vue-router";`（顶层 side-effect import → 本文件是 module，`declare module "vue-router"` 是 augmentation）
  - 4–10：`interface RouteMeta { title?; icon?; hidden? }`（合理的接口合并）
  - 13–15：`interface RouteLocationNormalized { meta: RouteMeta }`
  - 18：`type RouteRecordName = string | symbol;`
  - 19：`type RouteLocationRaw = string | object;`
  - 问题：`RouteRecordName` / `RouteLocationRaw` 在 vue-router 里是 **type alias**，declaration merging 只对 interface/namespace 生效，不能用 augmentation 重定义已有 type alias。`tsconfig.json:20` 的 `skipLibCheck:true` 会跳过 .d.ts 内部报错，但增补对合并后模块类型形状的影响仍在。
- `ruoyi-web-vue3-ts/src/router/vue-router.d.ts`（16 行，**ambient module definition**）
  - 全文唯一的 `import { DefineComponent } from "vue";` 嵌套在 `declare module "vue-router" { ... }` 块内（第 2 行）；文件顶层无 import/export → 是 script 文件，其 `declare module "vue-router"` 是**环境模块定义**，把 “vue-router” 声明为只含 `RouteRecordRaw`（interface）、`createRouter`、`createWebHistory`（返回 `any`）的模块，**没有** `useRoute`/`useRouter`/`RouteLocationRaw` 等导出。
  - 真实 vue-router 自带完整类型，这份 shim 是早期类型未接通时的粗兜底；它与 `src/vue-router.d.ts` 同时存在，且都被 `tsconfig.app.json` 的 `include: ["env.d.ts","src/**/*","src/**/*.vue"]`（`tsconfig.vitest.json` extends app）纳入编译。

**[待升级后实测]** 确切是哪一份遮蔽了 value 导出，不能只靠读断定。建议在升级后的分支上做受控删除实验（每步跑 `npm run type-check`，可随时 `git checkout` 还原）：
1. 先不动 Breadcrumb suppress；升级 vue/vue-tsc/typescript 并同步依赖后跑 type-check，记录新工具链下的**真实**错误清单（票面预期 defineProps/withDefaults/插槽等 3.3→3.5 收紧）。
2. 若删除 `src/router/vue-router.d.ts` 这份 ambient shim 后 type-check 不变或变好，说明它冗余/有害（真实 vue-router 类型已覆盖 createRouter/createWebHistory/RouteRecordRaw），删除它。
3. 把 `src/vue-router.d.ts` 收敛为**只做接口增补**：保留 `RouteMeta`（及确有必要的 `RouteLocationNormalized`）合并，**删掉第 18–19 行对 `RouteRecordName`/`RouteLocationRaw` 的 type alias 重声明**（遮蔽 value 导出的高度嫌疑）；若业务代码依赖更宽的 `RouteLocationRaw`，在使用处用 vue-router 原生类型或局部断言，而不是重定义模块类型。
4. 根因修掉、`useRoute/useRouter` 的 TS2305 消失后，再删 `Breadcrumb/index.vue:15-16` 的 `@ts-expect-error`；若新工具链先报 TS2578（suppress 未使用），也是根因解除的信号，但仍要确认第 17 行 import 在无 suppress 时确实 0 error。**不要在根因未修时单独删 suppress。**

---

## 4. 本地环境前置与建议实施顺序

本地 `node_modules` 是 PR #36（vite 8 / @vitejs/plugin-vue 6 / vitest 5，已合 main）之前的旧树：package.json 声明 vite `^8.4.2`、plugin-vue `^6.1.1`、vitest `^5.1.2`，实装却是 vite 4.5.13、plugin-vue 3.2.0、vitest 0.18.1。type-check 只用 vue-tsc/TS（这两个仍是旧版且与 package.json 一致），所以基线 exit 0 有效；但 build/dev/test 会吃到旧打包器。

建议实施顺序（专门分支，不在本研究会话内执行）：
1. `git checkout -b chore/vue35-vue-tsc-upgrade`（工作区只有未跟踪本地文件，开分支安全；勿提交那些本地杂项）。
2. `cd ruoyi-web-vue3-ts`；先按 lockfile 干净同步：`npm ci --legacy-peer-deps`（CI 同款，复盘附录 B/C）。若报 package.json 与 package-lock 不同步，退回 `npm install --legacy-peer-deps` 更新 lockfile 后再继续。
3. 升包（vue 与 server-renderer 同版本线，一条 vue 命令即可，server-renderer 自动随 vue）：
   - `npm install vue@~3.5.47 --legacy-peer-deps`
   - `npm install -D vue-tsc@^2.2.12 typescript@~5.6.3 --legacy-peer-deps`
   - TS 也可用更新的 5.9.x；vue-tsc 2.2.12 peer 硬下限是 `>=5.0.0`，但 5.6+ 与票面、旧 `ignoreDeprecations:"5.0"`、`@vue/tsconfig@0.1.3` 更顺。
4. 留意旧 tsconfig：`tsconfig.json:15` 的 `"types": ["vite/client","element-plus/global","vue/ref-macros"]` 中 `vue/ref-macros` 是旧 reactivity transform 的类型入口，vue 3.5 下可能已不存在，若报无法解析则从 types 数组移除；`tsconfig.app.json:6` 与 `tsconfig.vitest.json:5` 的 `"ignoreDeprecations":"5.0"` 在新 TS 下若提示不再需要/非法，按报错调整；`@vue/tsconfig` 0.1.3 较旧，必要时在 0.x 内跟进，但非前置。
5. `npm run type-check`，按新错误清单清理（重点第 3 节两份 d.ts 与 Breadcrumb；defineProps/withDefaults/插槽收紧），每修一组跑一次 type-check。
6. 全门禁：`npm run lint:check`（0 error，warning 不显著上升）、`npm run test`（`vitest run`，当前 src 单测可能为 0，脚本带 `--passWithNoTests`）、`npm run build-only:prod`、本地 `npm run dev` 烟测登录页 + 首页 `src/views/index.vue`（5 个 canvas；echarts 另在 `src/views/monitor/cache/index.vue` 与 `src/view/Doctor/index.vue` 使用，非“唯一”）。
7. 推分支开 PR，让 `.github/workflows/ci.yml` 前端门禁（lint:check / type-check / test / build-only:prod）跑绿；PR 说明引用本笔记、issue #60 与复盘附录 C。跨大版本即使 CI 绿也要人工烟测后再合（复盘附录 C #36/#42 教训），不要直接合 main。

验收以 issue #60 正文清单为准（type-check / lint:check / test / build-only:prod / dev 烟测 / CI 全绿）。本笔记只把“版本兼容”与“类型债根因/顺序”从未知变为已知；截至 2026-12-14，升级与类型修复**尚未实施**，#60 保持 open。

---

## 5. 来源（primary）

- 本仓文件：`ruoyi-web-vue3-ts/package.json`、`src/components/Breadcrumb/index.vue`、`src/vue-router.d.ts`、`src/router/vue-router.d.ts`、`tsconfig.json`、`tsconfig.app.json`、`tsconfig.vitest.json`、`src/router/index.ts`、`src/views/index.vue`、`src/views/monitor/cache/index.vue`、`src/view/Doctor/index.vue`。
- 本仓命令（2026-12-14，`ruoyi-web-vue3-ts`）：`npm run type-check` → exit 0；`node_modules/*/package.json` 版本直读；`git status` / `git rev-parse --abbrev-ref HEAD`（main，仅未跟踪文件）。
- npm registry（`npm view`，2026-12-14）：`vue@3.5`（version + dependencies + peerDependencies）、`vue-tsc@2`（version + peerDependencies）、`typescript@5`（versions）、`element-plus@2.9.7` / `pinia@2.3.1` / `vue-router@4.5.0`（peerDependencies）。
- 既有复盘：`docs/retro/2026-12-12-spec-15-rollout.md` 附录 B（Breadcrumb `@ts-expect-error` 承重、TS2305 useRoute、CI/lint/CRLF）、附录 C（PR #42 TS7026 根因 vue-tsc 0.38、dependabot ignore typescript/vite、#36 vite8/plugin-vue6/vitest5 四连跳与 `--legacy-peer-deps`、批量合并与“跨大版本人工烟测”教训）。

---

## 6. 实施结果回填（2026-12-14，PR #63）

> 本节为同日实施后的回填，更新文首第 5 行与第 4 节末「未实际执行依赖升级 / 升级与类型修复尚未实施」的**调研时点**状态：升级与类型清理已在分支 `chore/vue35-vue-tsc-upgrade` 完成并开 PR #63（draft、CI 全绿）。**截至本回填，PR #63 仍未转 ready、未合 main，issue #60 保持 open**；是否合并由维护者人工跨大版本人工烟测后决定。

### 6.1 提交与 CI

- 分支 `chore/vue35-vue-tsc-upgrade`，相对 `origin/main`（ff90515）两个提交：
  - `29a6944` `chore(deps): 升级 vue 3.5.47 / vue-tsc 2.2.12 / TS 5.6.3 并清理 vue-router 类型债`
  - `b3935f1` `fix(workflow): 修正 diagram-js overlays 导入大小写以通过 Linux CI`
- PR #63：<https://github.com/zhengcookie/Ruoyi-MediTrust/pull/63>，`isDraft=true`、state OPEN、head `b3935f1`；CI run 49215957922 全绿（前端 lint:check / type-check / test / build-only:prod + 后端单测）。Node 20 对 vitest 5 的 EBADENGINE 仅警告，未改 CI Node 版本。

### 6.2 实际落地版本（`ruoyi-web-vue3-ts/package.json`）

| 包 | 调研时 | 实际落地 |
|---|---|---|
| vue | `~3.3.4`（实装 3.3.13） | `~3.5.47` |
| vue-tsc | `^0.38.9` | `^2.2.12` |
| typescript | `~5.0.4` | `~5.6.3` |
| @vue/tsconfig | `^0.1.3` | `^0.7.0` |

- `@vue/server-renderer` 未在 package.json 直接列，随 vue 自动锁 3.5.47（验证第 0 节结论 #1）。
- pinia / vue-router / element-plus 的 package.json range **未改**，lockfile 解析到新版且 peer 兼容；pinia 2.3.1 的 vue `^3.5.11` 要求被 vue 3.5.47 满足（第 0 节结论 #3）。`package-lock.json` 404 行变更；本地旧 `node_modules` 是 PR #36 前的 vite 4 / vitest 0.18 树，烟测与构建前需 `npm ci --legacy-peer-deps`（或 install）同步。

### 6.3 vue-router 类型债与 Breadcrumb suppress 的最终处置（第 3 节受控实验结果）

- **删除** ambient shim `ruoyi-web-vue3-ts/src/router/vue-router.d.ts`（整文件 16 行）：那份无顶层 import/export 的 `declare module "vue-router"` 粗兜底只含 createRouter / createWebHistory / RouteRecordRaw 且多为 `any`，不含 useRoute / useRouter。
- `ruoyi-web-vue3-ts/src/vue-router.d.ts` **收敛为仅 interface 声明合并**：保留 `interface RouteMeta { title?; icon?; hidden? }`；删除 `interface RouteLocationNormalized { meta: RouteMeta }` 增补，以及 `type RouteRecordName = string | symbol`、`type RouteLocationRaw = string | object` 两个 type alias 重声明（type alias 不能 declaration merging），并加注释说明原因。
- 根因清除后，**删除** `ruoyi-web-vue3-ts/src/components/Breadcrumb/index.vue:15-16` 的 `@ts-expect-error` 抑制注释（含续行说明，共两行）；第 17 行 `import { useRoute, useRouter } from "vue-router";` 保留，新工具链 type-check 通过（既无 TS2305，也无 TS2578 未使用指令）。
- 诚实边界：ambient shim 删除与 `vue-router.d.ts` alias 清理在同一提交 `29a6944` 落地，未再单独二分「哪一份是唯一主因」；最终以「两份问题声明一并清除 + suppress 可删 + type-check 绿」收口。第 3 节「确切哪一份遮蔽需受控删除实验」的待验证项以此方式关闭。

### 6.4 新工具链的额外修复（调研笔记未预见）

- `tsconfig.app.json`：`extends` 由 `@vue/tsconfig/tsconfig.web.json` 改为 `@vue/tsconfig/tsconfig.dom.json`（@vue/tsconfig 0.7.0 配置布局变更，web 配置改名 dom）；删除 `ignoreDeprecations:"5.0"`；新增 paths 映射 `"@wangeditor/editor-for-vue": ["./node_modules/@wangeditor/editor-for-vue/dist/src/index.d.ts"]`——`@wangeditor/editor-for-vue@5.1.12` 的 package.json `exports` 只有 import/require、漏了 types 条件，现代 Bundler 解析报 TS7016，显式映射到包自带类型（仅类型解析；Vite 运行时仍走 exports，不受影响）。
- `tsconfig.vitest.json`、`tsconfig.config.json`：均删除 `ignoreDeprecations:"5.0"`；后者 extends 由 `@vue/tsconfig/tsconfig.node.json` 改为 `@vue/tsconfig/tsconfig.json`。
- 第 4 节 step 4 曾预测 `vue/ref-macros` 类型入口可能要从 `tsconfig.json` 移除——实际 `tsconfig.json` 未改、未触发该问题；真正需要的是上述 @vue/tsconfig 配置改名、ignoreDeprecations 清理与 wangeditor exports 补类型三处。
- Linux CI 大小写修复（提交 `b3935f1`）：`ruoyi-web-vue3-ts/src/views/workflow/activiti/processViewer/index.vue:21` 的 `import type Overlays from "diagram-js/lib/features/overlays/overlays"` 改为 `.../overlays/Overlays"`（真实类型文件为 `Overlays.d.ts`，大写 O；Ubuntu 大小写敏感文件系统报 TS2307，Windows/macOS 不敏感故本地不复现；`import type` 编译期擦除，无运行时影响）。这是 PR #63 首次 CI 红的唯一新增问题，修复后全绿。

### 6.5 烟测与新发现的既有降级 bug（独立 #74，非本次回归）

- admin 五页（`/admin/users`、`/admin/hospital`、`/admin/record-meta`、`/admin/audit`、`/admin/summary`）在本地无 FISCO 环境烟测。`/admin/summary`（`ruoyi-web-vue3-ts/src/view/Admin/OperationSummary.vue:21`）白屏：`TypeError: Cannot read properties of undefined (reading 'pending')`。
- 经活体响应 + main / vue 3.3 对照，确认为**既有全栈降级缺陷、非 vue3.5 升级回归**（升级仅改 .d.ts / tsconfig / 依赖，运行时类型擦除，不可能制造 `undefined`）：无 FISCO 时 `GET /admin/evidenceSummary` 返回粘连双 JSON——正常 `available:false` 降级体之后被追加 `{"msg":"java.io.IOException: The current thread was interrupted","code":500}`。前端 axios 对解析失败整段静默保留为字符串，`ruoyi-web-vue3-ts/src/utils/request.ts:125` 对字符串取 `res.data.code` 得 undefined 并默认按 code 200 放行、`:173` 返回 string，`ruoyi-web-vue3-ts/src/api/medical.ts:694-700` 的 `requestT` 以 `as unknown as T` 掩盖运行时 string，`OperationSummary.vue:21` 读 `summary.evidence.pending` 抛 TypeError。后端 `HRIP_Backend_match/ruoyi-framework/src/main/java/com/ruoyi/framework/web/exception/GlobalExceptionHandler.java:89-106` 的 `handleRuntimeException` / `handleException` 直接 `AjaxResult.error(...)` 且**无 `response.isCommitted()` 守卫**，响应提交后晚到的中断异常把第二份 body 追加进同一输出流。
- 已开独立 follow-up issue **#74**（bug + needs-triage）：<https://github.com/zhengcookie/Ruoyi-MediTrust/issues/74>，含完整 file:line、修法（FISCO 探活 fail-fast 超时 / 中断隔离 + GlobalExceptionHandler post-commit `isCommitted()` 守卫 + `T9EvidenceSummaryTest` 回归；前端 request.ts 识别字符串 / 解析失败 / 非 2xx 并 reject、收窄 `as unknown as`、OperationSummary 可选链 + 错误空态）与验收标准。**不夹带进 PR #63**。
- 经典首页 `ruoyi-web-vue3-ts/src/views/index.vue` 的 5 个 echarts 因 `ruoyi-web-vue3-ts/src/router/dynamicRoutes.ts` 整文件被注释而未挂载，dev 下不可达；当前唯一可达 echarts 是 `/doctor/index`（需医生角色），admin 会话未覆盖。故 dev 人工烟测 checkbox 未勾；跨大版本即使 CI 绿仍建议人工烟测后再合（复盘附录 C，PR #36 / #42 教训）。

### 6.6 截至本回填的状态

- 研究笔记第 5 行「未实际执行依赖升级」、第 4 节末「升级与类型修复尚未实施」为 **2026-12-14 调研时点**状态；实施已于同日在 PR #63 完成（draft、CI 绿）。
- PR #63 保持 draft，转 ready / 合 main 等维护者明确指令；issue #60 保持 open（已在 #60 发状态评论并把进度 90% 写入正文「## 进度」区）；summary 双 JSON 降级 bug 由 #74 独立跟踪。
