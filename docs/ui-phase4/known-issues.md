# 收尾补测发现的既有问题（未夹带修复）

日期：2026-12-23。范围：验收补测及证据整理。下列问题不是视觉改造引入的新回归；本轮没有修改业务、认证或权限实现。

> 处置决定（2026-12-23 21:28）：验收方明确选择“仅关闭 UI 视觉升级票”。本页记录当时的判定与各自的原验证状态，不因 UI 票按限定视觉范围关闭而转 PASS；由独立功能/环境/缺陷工作跟进，见[范围验收与关闭记录](../ui-redesign/acceptance-closure.md)。其中第4节为当时复验新发现，原始基线没有表单项绑定；后续经授权独立修复的记录见第5节，修复后的实机复验仍 BLOCKED。
>
> 状态更新（2026-12-23 晚）：管理员入口已由证实用当前后端真实有效管理员账号在[补验记录](round-4-admin-and-release-recheck.md)中完成 10 项交互，结果为 PASS。下面第 1 节保留稍早的测试账号与数据库状态，不再代表当前管理员运行状态。全阶段仍有医生/患者当前账号复验、链服务和写入流程的验收边界，详见补验记录第 4 节。
>
> 患者端补充：已用用户提供的当前患者会话完成 1366×768 真实只读回归，20 项断言 PASS、12 次实际 GET 均 HTTP 200，详情见[患者实时只读补验](round-5-live-patient-readonly-addendum.md)。随后实测验真仍未取得回执：界面正确呈现“链上服务不可用，无法完成链上回执校验”，后端仍报 `create BcosSDK failed` / `init channel network error` / `failed for cert missing`，故链上验真仍为 BLOCKED；未改证书或后端配置。患者写流程与退出登录未在本轮执行。
>
> 医生端补充（2026-12-23 晚，用户重新登录当前测试会话后）：用当前真实医生 `testdoc` 会话完成只读复验，**30 项检查：27 PASS、1 FAIL、2 BLOCKED**，16 个真实 GET 全 HTTP 200、无写请求、无控制台异常；见[医生端实时只读补验](round-7-live-doctor-readonly-addendum.md)。原有小样本/旧账号历史仍保留，不覆盖。新发现一项既有校验缺陷（下面第 4 节）；已有回填态病历详情与真实链上验真仍 BLOCKED，整体不签“全阶段全部 PASS”。

## 1. 管理员运行入口（稍早测试账号条件下 — 历史 BLOCKED，现已补验 PASS）

- `demo_admin`：真实 `POST /login` 为 HTTP 200、业务码 403，提示医疗身份角色与授权角色冲突。之前探针和最终回归均可复现。
- `admin`：按项目升级文档所称的本地演示账号做了一次真实登录表单验证；后端业务码 401，提示用户名或密码错误，未进入管理员工作台，见 [探针 JSON](evidence/admin-login-probe.json) 与[截图](evidence/admin-login-probe.png)。未使用、打印或写入真实用户凭据；未改账号、角色、数据库或响应。
- 结论：现有环境没有已验证可用的管理员会话。需要环境负责人提供当前数据库中真实有效且具备管理员权限的本地测试账号，或修复种子/角色配置；不由前端绕过权限。

## 2. 401 失败分支触发 Pinia 未激活 — PRE-EXISTING / 未修复

- 既有 `ruoyi-web-vue3-ts/src/view/Login.vue` 登录失败 `.catch` 记录 `console.error("登录错误:", error)`，所以真实 401 被浏览器记为 console error；随后仍刷新验证码，未建立登录态。
- 同一失败请求进入既有 `ruoyi-web-vue3-ts/src/utils/request.ts:175`：401 分支调用 `userStore().LogOut()`。实测异常 `[🍍]: "getActivePinia()" was called but there was no active Pinia...`。
- `git show HEAD:ruoyi-web-vue3-ts/src/main.ts` 和当前入口均只有路由、Element Plus 的安装，无 `createPinia()`；源码检索未发现 `setActivePinia` 或应用安装 Pinia。当前 `main.ts` 相对 HEAD 只新增医疗样式导入，`request.ts` 和 `stores/` 均无改动。该缺陷属于既有认证失败/会话过期处理，不是 CSS 升级引起。
- 影响：账号或密码错误可显示原错误提示，但 401 清理/过期重定向分支不能在预期 Pinia 上下文完成；本次未执行 token 过期或其他写操作测试，不扩大影响结论。管理端其他登录问题也可能暴露此异常。
- 建议单独修复：在应用入口安装已有 Pinia 依赖并评估所有 store 的初始化路径；为 401/过期场景增加真实回归。禁止通过删掉错误日志、跳过 401 处理或改后端返回码伪装解决。

## 3. 其他已知边界

- FISCO RPC 端口不可达，医生/患者真实验真均报告链上服务不可用；没有可信链上回执。本轮未在外部运行环境中重部署合约或修改后端配置。
- 医生“健康大屏”无对应注册路由且该历史组件并非真实统计源；保留为基线既有 FAIL，未擅自改菜单、路由或数据。
- 写业务事务（新挂号、实际病历保存/签署、授权授予/撤销、注册重提等）未执行；医生与患者仍只能对有证据的只读展示、入口、开合与校验记 PASS。

## 4. 医生新增病历表单的行内必填规则未触发 — 历史验收判定（后续独立修复见第5节）

- 日期：2026-12-23 晚；位置：`ruoyi-web-vue3-ts/src/view/Doctor/MedicalRecords.vue` 的“填写病历”Dialog。证据：[校验后的真实截图](evidence/live-doctor-record-validation-1366x768.png)、[判定数据](evidence/live-doctor-readonly.json)。
- 现象：患者姓名、医院名称、科室为空时点击“保存”，没有出现任何 Element Plus 行内必填错误（`.el-form-item__error`、`.is-error`、`aria-invalid` 均无），而是直接进入预约关联警告“请先选择要关联的就诊预约”。断言 `renderedFormItems=0`，Dialog 内实际为 `el-descriptions` 的 20 个描述单元格。现有 `saveRecord` 先 `await recordFormRef.value.validate()`，再判断新增表单是否选了 `appointmentId`；因此观察到的是 `validate()` 未拦截空字段，而非视觉退步或网络失败。
- 来源与安全边界：`rules` 对象本身在累计 diff 中未改，但阶段3已披露把 `saveRecord` 的 `validate(callback)` 改为可 await 的 `.validate().catch(() => false)`（见[第三阶段记录](../ui-redesign/phase-3-verification.md)第 53、87 行）。本轮没有改产品代码，也未用 HEAD 旧版运行对照，因此不能把当前状态称为完全未改动的原始实现，也不能断定旧版必现或由控制流改写引入。原有预约业务 guard 仍然阻止这条空表单保存，无写请求、弹窗未关闭；没有填写真实业务字段、没有保存或签署。该检查记 **FAIL（当前工作区实现、独立问题）**；需要单独立项确认表单/校验绑定与来源并补回归，产品可另票跟踪。
- 相关但不同的 BLOCKED：当前医生病历列表 17 条全部只读，编辑入口为 0，无法从真实列表验证“已有病历回填态”的详情；不通过改角色/数据或伪造回填来绕过。真实 FISCO 验真仍因既有节点/证书失败而阻塞；首页“区块高度/交易总数”为独立只读展示，不等于验真成功。

## 5. 后续处置（2026-12-23 22:37）

- 上文是各次验收当时的记录，保持原样。验收方随后明确授权把退出会话、角色主页入口与病历校验反馈作为独立缺陷修复，不在本清单内直接改成 PASS。
- 修复提交 `bbc8c09`（账号菜单与退出）、`4c478c8`（病历编辑必填反馈及原视觉阶段夹带的校验控制流收口；仅重组尚未推送的本地提交）的边界、自动化通过结果和仍然缺少的实机证据见[独立缺陷修复记录](../ui-redesign/defect-fixes.md)。两项实时复验仍 **BLOCKED**；第 2 节 401 的 Pinia 上下文问题、真实链上验真和真实写事务没有随这两项修复处理。
