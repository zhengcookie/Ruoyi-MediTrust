# 第四阶段补验：管理员真实交互与工程复检（2026-12-23 晚）

> 本记录补充 [verification.md](verification.md) 的收尾结果，不覆盖其历史原始数据。先前“管理员无可用会话”的记录对应当时的测试账号与数据库状态；本轮使用当前后端真实有效的管理员身份进入，管理员页面不再是运行 BLOCKED。全系统仍未满足最终 PASS 条件，详见第 4 节。
>
> **后补（2026-12-23 更晚）：** 用户已提供当前已登录的患者会话，该会话的 1366×768 真实只读页面、弹窗、主题及 API 已完成补验，结果 20 PASS，见[患者实时只读补验](round-5-live-patient-readonly-addendum.md)。因此下文“当前患者尚未复验”仅指本记录当时；当前患者写流程、退出、医生端现时复测及链上成功回执仍未覆盖，整体结论不变。本轮工程检查未被补验重跑或改写。

## 1. 当前验证范围

- 工作区 `D:\RUOYI_medical_trust\Ruoyi-MediTrust`，操作对象为现有 Vite 前端 `http://localhost:5173` 和真实本地后端。未模拟接口响应、未改写角色、未绕过鉴权。
- 管理员账号通过真实登录页和后端 `/login` 建立会话，后端返回管理员用户信息；不将凭据写入报告、截图或脚本。
- 本轮新增产品源码修改仅 [HospitalDict.vue](../../ruoyi-web-vue3-ts/src/view/Admin/HospitalDict.vue) 的响应式断点：`:lg="12"` 调整为 `:xl="12"`，避免 1366 宽度下医院/科室表格在并排半栏中被迫挤压；仍复用医疗令牌与 Element Plus，不涉及接口或业务规则。其余为本次报告及证据归档。
- 管理员页面没有保留到改造前截图；本轮只交付实际改造后的截图。不能将源码或旧占位数据称作改造前后对比。

## 2. 管理员运行回归

真实浏览器交互 10 项，全部 PASS；机器结果 [runtime-admin-interactions.json](evidence/runtime-admin-interactions.json)，日志 [runtime-admin-interactions.log](logs/runtime-admin-interactions.log)。未执行删除、停用、角色授权或字典提交等写事务。

| 检查 | 真实观察 | 状态 |
|---|---|---|
| 主题设置选项 | 账户菜单打开设置后列出 8 个既有预设，当前海洋蓝，主色变量 `#0277bd` | PASS |
| 主题切换、持久化与恢复 | 主色切到暖阳橙，`warm` 写入本地主题；刷新仍为暖阳橙 `#f4511e`；再切回海洋蓝恢复 `#0277bd` | PASS |
| 设置弹窗 | 实际打开标题“设置”Dialog，5 个输入控件；1366×768 下边界为 x=433/y=16/宽500/高446，取消可关闭 | PASS |
| 侧栏菜单与路由 | 逐项真实点击“概览 / 用户角色 / 机构字典 / 病历元数据 / 审计日志 / 运营汇总”，URL、高亮、页头“管理控制台”和页面标题一致 | PASS |
| 用户与角色 | 用户初始 7 行，查 `admin` 后真实结果 1 行、`Total 1`，重置恢复 7 行；切到“角色”有 4 行真实角色数据 | PASS |
| 机构字典弹窗与校验 | 新增医院打开空表单；名称为空保存提示“名称不能为空”，不提交；编辑第一行带回真实值，标题为“编辑医院”；取消后两弹窗均可关闭 | PASS |
| 病历元数据 | 初始 17 条；筛选 `VOID` 为 0 并显示“暂无病历元数据”；恢复条件 17 条；刷新后仍取真实 17 条 | PASS |
| 审计日志 | 初始 20 行，总数与当次实时响应同值；仅登录筛选时返回行均含 `LOGIN` 且总数降低；重置恢复原总数；下一页为第 2 页且真实请求新的 20 行。审计总数会因本次真实读取产生新审计而变化，脚本按同一响应对照而非硬编码固定数 | PASS |
| 运营汇总 | 四卡为 0 / 17 / 0 / 100%，与实时响应归一化结果及状态分布一致；`available=false` 显示“链上服务当前不可用”的降级说明；统计表显示患者 4、医生 1、管理员 1 与预约/病历各状态计数 | PASS |
| 退出与会话保护 | 真实调用退出接口得到 HTTP 200 / 业务码 200；回到 `/login`，令牌清空，登录表单可见；退出后访问 `/admin/index` 被带回登录页，无管理员数据接口继续请求 | PASS |

本轮管理员浏览器交互未发现控制台错误、页面异常、失败请求或 HTTP 错误响应。该观察仅对上述已执行路径成立。

### 2.1 管理员页面实际截图

以下为本地真实后端数据渲染，没有填入 demo 数据。六个页面均有 1920×1080、1366×768、1024×768、768×1024 实际成功输出（见文件名），不为缺失宽度补造图。1366 常规宽度为后续补拍，测量见 2.3 节。

| 页面与路由 | 截图 |
|---|---|
| 管理台概览 `/admin/index` | [1920×1080](evidence/runtime-admin-index-1920.png) · [1366×768](evidence/runtime-admin-index-1366.png) · [1024×768](evidence/runtime-admin-index-1024.png) · [768×1024](evidence/runtime-admin-index-768.png) |
| 用户与角色 `/admin/users` | [1920×1080](evidence/runtime-admin-users-1920.png) · [默认列表 1366×768](evidence/runtime-admin-users-1366.png) · [筛选后 1366×768](evidence/runtime-admin-users-filtered-1366.png) · [角色页 1366×768](evidence/runtime-admin-users-roles-1366.png) · [1024×768](evidence/runtime-admin-users-1024.png) · [768×1024](evidence/runtime-admin-users-768.png) |
| 机构字典 `/admin/hospital` | [1920×1080](evidence/runtime-admin-hospital-1920.png) · [1366×768](evidence/runtime-admin-hospital-1366.png) · [1024×768](evidence/runtime-admin-hospital-1024.png) · [768×1024](evidence/runtime-admin-hospital-768.png) |
| 病历元数据 `/admin/record-meta` | [1920×1080](evidence/runtime-admin-record-meta-1920.png) · [默认列表 1366×768](evidence/runtime-admin-record-meta-1366.png) · [空状态 1366×768](evidence/runtime-admin-record-meta-empty-1366.png) · [1024×768](evidence/runtime-admin-record-meta-1024.png) · [768×1024](evidence/runtime-admin-record-meta-768.png) |
| 审计日志 `/admin/audit` | [1920×1080](evidence/runtime-admin-audit-1920.png) · [默认列表 1366×768](evidence/runtime-admin-audit-1366.png) · [筛选 1366×768](evidence/runtime-admin-audit-filtered-1366.png) · [1024×768](evidence/runtime-admin-audit-1024.png) · [768×1024](evidence/runtime-admin-audit-768.png) |
| 运营汇总 `/admin/summary` | [1920×1080](evidence/runtime-admin-summary-1920.png) · [1366×768](evidence/runtime-admin-summary-1366.png) · [1024×768](evidence/runtime-admin-summary-1024.png) · [768×1024](evidence/runtime-admin-summary-768.png) |

### 2.3 1366×768 常规宽度补拍

对六个管理员路由重新用真实管理员会话逐一导航，等待真实接口及渲染稳定后截图并测量。此轮为只读页面导航，不提交业务表单，无产品源码变化。

| 路由 | 实际表格行数 | 文档可见宽度 / 滚动宽度 | 页面标题 / 页头 |
|---|---|---|---|
| `/admin/index` | 模块表 5 行 | 1366 / 1366 | 管理台概览 / 管理控制台 |
| `/admin/users` | 用户 7 行，显示 `Total 7` | 1366 / 1366 | 用户与角色管理 / 管理控制台 |
| `/admin/hospital` | 医院 2 行、科室 1 行 | 1366 / 1366 | 机构字典 / 管理控制台 |
| `/admin/record-meta` | 17 行，宽表内部滚动 | 1366 / 1366 | 病历元数据 / 管理控制台 |
| `/admin/audit` | 当前页 20 行，总数以真实响应为准 | 1366 / 1366 | 审计日志 / 管理控制台 |
| `/admin/summary` | 汇总表共 11 行 | 1366 / 1366 | 运营汇总 / 管理控制台 |

六页均无页面级横向滚动；真实 `GET /getInfo` 及对应业务查询为 HTTP 200。浏览器控制台错误、页面异常、失败请求、HTTP 错误、告警均为 0。结果 [runtime-admin-pages-1366.json](evidence/runtime-admin-pages-1366.json) / [日志](logs/round5-admin-pages-1366.log)。

**视觉边界（B 类，保留）：** 病历元数据和审计日志包含较多业务列，1366 下宽表需要横向查看；病历元数据右侧列在当前视口部分隐藏，需要滚动表格，未丢弃列或数据。该限制保留记录，不以截图视口裁切误判为接口/页面溢出。更深层的宽表固定列/密度方案留待后续独立 UI 优化，不在已冻结的本轮源码中夹带。

### 2.2 真实交互截图

[主题设置](evidence/runtime-admin-theme-menu-1366.png) · [切换暖阳橙后](evidence/runtime-admin-theme-warm-1366.png) · [恢复海洋蓝](evidence/runtime-admin-theme-restored-1366.png) · [设置 Dialog](evidence/runtime-admin-settings-dialog-1366.png) · [医院编辑 Dialog](evidence/runtime-admin-hospital-edit-1366.png) · [医院新增校验](evidence/runtime-admin-hospital-validation-1366.png) · [审计第 2 页](evidence/runtime-admin-audit-page2-1366.png) · [退出后的登录保护](evidence/runtime-admin-logout-guard-1366.png)。

![管理员概览 1920×1080](evidence/runtime-admin-index-1920.png)

![机构字典 768×1024](evidence/runtime-admin-hospital-768.png)

## 3. 本轮工程复检

最终源码修改后实际执行：

| 命令 | 结果 | 日志 |
|---|---|---|
| `npm.cmd run type-check` | PASS，退出 0 | [round4-type-check.log](logs/round4-type-check.log) |
| `npm.cmd test -- --run` | PASS，4 个测试文件 / 13 个测试全部通过 | [round4-tests.log](logs/round4-tests.log) |
| `npm.cmd run build:prod` | PASS，退出 0；仍有主包大于 500 kB 的 Vite 提示 | [round4-build.log](logs/round4-build.log) |
| `git diff --check` | PASS，无空白错误（仅行尾转换提示） | 命令实测 |

测试中请求拦截器既有用例会打印一条预期错误日志；不是新增失败。未增加依赖；未修改后端、API、Pinia 业务状态、路由定义或权限。修改保留在工作区，未提交。

## 4. 尚不能给全阶段 PASS 的原因

1. **医生、患者当前账号尚未完成本轮复验。** 稍早轮次的真实登录、读取、ECharts、菜单和弹窗证据仍保存在 [verification.md](verification.md)；当前数据库变更后，旧测试账号被拒绝，不能把历史 PASS 写成当前实时复测值。需要当前有效的医生与患者测试账号（通过本地安全配置提供）。
2. **链服务不可用。** 运营汇总真实显示降级，管理员只验证了此提示和本地计数一致。FISCO RPC 仍不可达，未获得可验证的链上成功回执，验真状态保持 BLOCKED。
3. **写业务未做数据变更型回归。** 本轮管理员仅真实登录、退出、调整主题、查询与打开/校验/取消弹窗。用户停用、角色授权、字典保存、删除，以及医疗业务写入，不能算通过；应提供专用验收数据与清理方案。
4. **尚未修复的既有问题**见 [known-issues.md](known-issues.md)，包括失败认证的 Pinia 上下文异常和医生健康大屏既有无效入口，不应混入本轮纯 UI 修改。

**本轮判定：管理员真实交互与最终工程检查 PASS；全阶段整体仍为 BLOCKED。** 可推进交付评审，但不能称为全系统运行验收通过。
