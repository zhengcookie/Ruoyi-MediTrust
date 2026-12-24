# 第四阶段补测 · 窄屏布局与弹窗可读性

> 日期：2026-12-23　｜　范围：医生、患者的个人资料、预约/病历详情与表单
>
> **本轮结论：窄屏修正项 PASS（限定范围）；全系统 / 第四阶段仍是 BLOCKED。** 管理员页面尚未取得真实会话验收，不能推广为全系统通过。此补测只调整展示，不改变业务规则，不新增依赖。

## 1. 原始验收的边界

- 以[第四阶段实施与验收记录](verification.md)为改造基础；第三阶段总体并不是 PASS。本轮没有回退已有的 UI 改动或覆盖其他工作。
- 医生与患者使用真实本地账号、真实接口，在 Vite 开发站点实拍。Playwright 只转发已有 `/dev-api` 请求至本地后端，不改写响应、不跳过权限、不模拟成功。管理员仍未进入工作台，不参与本轮 PASS。
- 本轮共修改 4 个已有业务页、新增 1 个纯展示工具与 1 个单测文件。没有变更后端、`api/`、路由、Pinia、请求封装、`package.json` 或锁文件。

## 2. 实拍发现的问题与修复

| 问题 | 实拍表现 | 处理 |
|---|---|---|
| 医生/患者资料两列过挤 | 390px 下，窄卡片里固定宽标签把值压窄，邮箱断行生硬、部分资料截断 | 720px 以下使用单列 `el-descriptions`；标签与内容按屏宽调整，邮箱等长文本允许换行 |
| 患者预约卡片出现页面级横向滚动 | 卡内分页器不换行超出 278px 卡片，下一组分页按钮被裁切 | 窄屏分页换行，总数与按钮保持可达；表格保留 Element Plus 内部横向滚动，不删除字段 |
| 病历/预约详情弹窗难以阅读 | 390px 下仍使用双列，值被压得只剩少量字符；诊断表挤压在列内 | 600px 以下详情和病历表单切为单列；诊断区域单独占整行，表格在自己的区域横向滚动 |

病历诊断字段仍保留在同一份详情内容里，现病史、状态、创建日期等没有因布局调整被隐藏。窄屏做视觉换行/折叠排版，桌面仍是两列。本轮不更改 Element Plus 的字段规则、表单校验、提交入口或统计口径。

## 3. 修改文件与复用

路径相对于 `ruoyi-web-vue3-ts/src/`；代码位于工作区，未提交。

| 文件 | 改动 |
|---|---|
| `utils/responsive.ts:7-23` | `useMediaQuery(query): Ref<boolean>`。只观察 `matchMedia` 的匹配状态，初值桌面化，注册与清理监听；无业务状态、无额外依赖 |
| `utils/__tests__/responsive.spec.ts:48-65` | 两个真实挂载的组件单测：窄屏匹配 → 宽屏更新 → 卸载取消监听；缺少 `matchMedia` 时安全回退 |
| `view/Doctor/DoctorInfo.vue:10,37,89` | 医生基本资料响应式单/双列，现有 `el-descriptions` 复用 |
| `view/Patient/PersonalInformation.vue:10,37,88-91` | 患者资料响应式列数、标签宽度与长文本换行 |
| `view/Doctor/MedicalRecords.vue:103,221,291,1278-1293` | 病历详情与填写表单单列；诊断字段单独成行，内部表格滚动边界与窄屏覆盖 |
| `view/Patient/Reserveinformation.vue:66,199,972-1004` | 预约详情单列；预约记录分页窄屏可换行，表头/操作不被页级裁切 |

这组修复复用全局 tokens、`MedicalPageHeader`、现有详情/表单/分页组件，只新增视口观察工具，不造页面专用卡片或主题系统。

## 4. 最终实拍证据

### 4.1 390×844（窄屏）

真实浏览器完成医生首页/个人信息/预约/病历，以及患者个人信息/预约/病历共 7 个页面。每个页面 `document.scrollWidth === clientWidth === 390`，内容区宽 318px；未出现页面级横向溢出。宽表格在自己的 Element Plus 表格容器内滚动，不是删列后只剩一部分信息。

- [医生病历管理](evidence/mobile-doctor-records-390x844.png)、[患者病历管理](evidence/mobile-patient-records-390x844.png)；保留横向滚动提示。
- [患者个人信息](evidence/mobile-patient-info-390x844.png)、[患者预约](evidence/mobile-patient-appointments-390x844.png)、[医生个人信息](evidence/mobile-doctor-info-390x844.png)。
- [医生病历详情](evidence/mobile-doctor-dialog-390x844.png)、[患者预约详情](evidence/mobile-patient-dialog-390x844.png)、[医生填写病历表单](evidence/mobile-doctor-form-fill-390x844.png)、[患者挂号表单](evidence/mobile-patient-form-booking-390x844.png)。
- [诊断区域滚至右侧的截图](evidence/diagnostic-mobile-doctor-dialog-bottom.png)：用于确认窄弹窗内的诊断编码列仍可到达；诊断列表显示后端实际返回的“无结构化诊断字段”，未改变数据。
- [机器测量](evidence/mobile-check-390x844.json)、[弹窗测量](evidence/round2-responsive-dialogs.json)、[表单测量](evidence/round2-mobile-forms.json)。四类错误计数（console/page/requestFailed/未授权 HTTP 状态外记录）均为 0。真实只读请求、页面路由和未提交表单没有触发新的后端写入。

### 4.2 768×1024、1366×768、1920×1080

| 宽度 | 检查与结果 |
|---|---|
| 768×1024 | 7 个页面真实重拍，`clientWidth === scrollWidth === 768`，无页面级横向溢出；[机器结果](evidence/mobile-check-768x1024.json) |
| 1366×768 | 页面/弹窗重拍：[医生病历](evidence/round2-after-doctor-1366x768.png)、[患者预约](evidence/round2-after-patient-1366x768.png)。侧栏 224px，医师主区 1142px，右边界 1366，表格不产生页面滚动 |
| 1920×1080 | 最终医生首页实拍：[首页](evidence/round2-final-doctor-home-1920x1080.png)。侧栏 224px、主区 1696px、根无横向溢出；两张 ECharts canvas 的绘制尺寸与 CSS 尺寸一致（935×210、1374×164）；[最终请求与控制台记录](logs/round2-final-doctor-home-1920.log) |

1920 最终样本 `/getAll`、`/blockchainInfo` 均 HTTP 200，响应顶层数据字段与既有接口一致，页面显示真实返回的医疗与链上数字。登录只使用已存在的本地测试账号，返回业务码 200。未用截图表现替代接口口径检查。

### 4.3 窄屏表单、弹窗与滚动

- **打开的表单，不是提交成功：** 医生“填写病历”真实打开后为 358×812px，宽高在 390×844 内；主体 `overflow-y:auto`，`scrollHeight=855 > clientHeight=686`，输入控件宽 192px，底部按钮在视口内。患者“挂号预约”真实打开后为 358×606.5px，主体 481px 高，输入宽 318px（日期 220px），无横向溢出。[测量](evidence/round2-mobile-forms.json)记录 `console/page/http` 三类错误为空；未向后端提交。
- **只读详情及开合：** 医生“病历详情”358×812px、患者“预约详情”358×569px，均在 390×844 内；医生详情文字完整、可纵向滚到底，患者详情的标签与值不再被压成竖排。测量见[弹窗与桌面回归](evidence/round2-responsive-dialogs.json)。底部“关闭/取消”保留，本轮未重新执行保存/取消预约等数据变更。
- **既有校验：** 本轮没有改校验器或必填规则；原第四阶段回归保留可复查的验证截图与记录。它只证明空表单校验展示，不证明写入成功。

## 5. 最终的工程检查

在最后一次源码修改后，按实际脚本重跑，三个进程分别退出 0：

| 命令 | 结果 | 最终证据 |
|---|---|---|
| `npm.cmd run type-check` | **PASS**；`vue-tsc` 无类型诊断 | [日志](logs/round2-typecheck.log) |
| `npm.cmd run test -- --reporter=dot` | **PASS**；4 个测试文件、13 个测试通过，其中本轮新增 2 个视图响应测试 | [日志](logs/round2-tests.log) |
| `npm.cmd run build-only:prod` | **PASS**；Vite 构建成功（5.11s） | [日志](logs/round2-build.log) |
| 实际页面与浏览器错误 | 本轮限定页面 **PASS**；上述浏览器样本未见 page error、失败请求或意外 HTTP 错误；桌面宽表无页面溢出，窄屏表格内滚动符合预期 | 本轮 JSON 和日志 |

测试输出仍有既有的 Vite loader CJS 提示及请求测试预期 stderr 日志，均不是测试失败；构建仍有既有的 >500kB chunk 警告。它们不阻断本轮，但不应解释为已治理。未将 UI 终验中的旧 `FAIL` 或 `BLOCKED` 改写。

## 6. 本轮判定与剩余阻断

| 检查项 | 状态 |
|---|---|
| 窄屏个人资料、预约分页、详情/表单布局实拍与错误检查 | **PASS**，仅医生/患者、真实本地环境、上述页面与视口 |
| 最终 TypeScript、既有单测及本轮单测、生产构建 | **PASS** |
| 1366、1920 宽度的最终补拍与真实医生首页接口/图表 | **PASS**（见上述范围） |
| 管理员页面验收 | **BLOCKED**，真实会话未建立；源码改造不等于运行验收 |
| 链上验真 | **BLOCKED**，FISCO RPC 不可达，仅验证真实错误提示，无成功验真结论 |
| 数据写作流程（新预约、签署/保存病历、授权变更、注册提交等） | **未完整验收 / 不记 PASS**；本轮只打开两个表单验证布局，没有伪造成功或代填提交 |
| 医生“健康大屏”既有坏入口、401 分支 Pinia 未安装、预约文案“必填/选填”矛盾 | 既有问题，本轮未夹带业务修复；见[既有问题记录](known-issues.md) |

**明确结论：窄屏 UI 修正通过限定范围验收；全阶段仍为 BLOCKED，不能宣布全系统可上线。** 后续如需继续扩大验收，仍需管理员合法账号、可用链服务、明确的写入测试数据/回滚边界。
