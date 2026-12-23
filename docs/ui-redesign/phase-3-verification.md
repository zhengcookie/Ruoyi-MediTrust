# MediTrust UI 升级：第三阶段视觉验收与功能回归

验收日期：2026-12-23（含同日工程收尾复测）  
代码基线：`main` @ `ac37239`，第二阶段及本次验收的修改仍在工作区，未提交、未合并。  
运行环境：本机 Vite `http://localhost:5173`，真实 Java 服务 `http://localhost:18085`，真实 Redis（验证码）。没有替换接口响应、伪造统计值或修改角色权限。

## 1. 结论

**整体结论：仍为 BLOCKED，不是整体 PASS。** 下述首次验收后的收尾复测已消除两个脚本过期导致的假 FAIL；管理员运行验收与真实链上验真仍受阻，健康大屏的既有无效入口也仍存在。后续工作区记录不等于本阶段已获准放行。

- **已验证通过的范围**：医生首页的视觉、真实数据、图表和尺寸联动；医生与患者的主要导航、弹窗、校验、主题切换、刷新和退出。最终兼容性回归 [日志](../ui-phase4/logs/final-verify-regression.log) 重新定位为已完成预约的只读“查看”和患者的“预约详情”真实按钮，实测 **28 项检查：27 项 PASS、0 项 FAIL、1 项 BLOCKED**（管理员登录）；专项检查记录 **9 项 PASS**。这里不包含管理员页面、真实链上验真或写入事务。
- **管理员回归 BLOCKED**：对现有 `demo_admin` 账号，真实后端返回 HTTP 200、业务响应 `code: 403`、`msg: "医疗身份角色与授权角色冲突，请联系管理员"`。收尾又通过登录表单实测了升级文档中记录的 `admin` 测试账号（不是新增或接管真实用户），后端返回账号或密码错误（`code: 401`）。两次均由后端真实拒绝，详见[管理员环境探针](../ui-phase4/evidence/admin-login-probe.json)。没有可用管理员账号，因此管理员菜单、管理页面、用户/角色入口和退出均未实际验证，不能沿用第二阶段的部分结论当作本轮通过。
- **一个既有功能缺陷为 FAIL**：医生侧栏“健康大屏”指向 `/doctor/health-dashboard`，当前路由表没有注册该地址；点击后会进入登录页。原医生导航就使用该路径，不是本次新增链接。健康大屏视图有硬编码展示数据，直接接线存在暴露非真实统计的风险，故未在验收中借机改路由或数据源，需产品确认入口去留及真实数据来源。
- **工程检查通过**：TypeScript、已有及新增的 11 个 Vitest 用例、生产构建均实际执行成功；没有新增依赖，构建仍有既有的体积提示。收尾仅修补自建回归脚本与证据文档，没有改写产品源码。

## 2. 改造前后截图

第二阶段改造前基线保留完整原页面；本轮改动后的截图均由真实浏览器访问本地运行服务获取。基线图只用于视觉对照，基线时的区块链数字 `2 / 2` 是当时环境快照；本轮真实接口返回 `0 / 0`，不能用基线图核对本轮数字。

| 改造前（原基线） | 改造后（本轮实测） |
| --- | --- |
| ![改造前医生首页](evidence/before-doctor-1366x844.png) | ![改造后医生首页，1366×768](evidence/after-doctor-home-1366x768.png) |
| 1366 桌面宽度，原图实际 `1366×844` | 实际视口 `1366×768` |
| ![改造前宽屏首页](evidence/before-doctor-1920x1156.png) | ![改造后宽屏首页，1920×1080](evidence/after-doctor-home-1920x1080.png) |
| 1920 桌面宽度，原图实际 `1920×1156` | 实际视口 `1920×1080` |

补充证据：[1024×768](evidence/after-doctor-home-1024x768.png)、[768×1024 紧凑侧栏](evidence/after-doctor-home-768x1024.png)、[8 套主题下拉菜单](evidence/theme-dropdown-1366x768.png)、[切换清新绿并刷新后仍生效](evidence/theme-forest-after-reload-1366x768.png)、[设置弹窗](evidence/settings-dialog-1366x768.png)。

### 实际观感

- 海洋蓝、白卡片、浅灰画布成为统一的视觉基线；侧栏从原来的彩色大图标竖条收敛为 224px 的业务菜单。文字选中态、图标对齐、标题层级和卡片边框更克制。
- 医生首页先展示“预约数量、病历数量、业务数据统计”，再展示“可信存证”。两项医疗数字在首屏优先可读；链上信息放到下方次级区域。没有修改指标的来源、计算或显示口径。
- 两种图表的字体、辅助色、提示框、坐标轴和网格统一。移除大面积渐变、重阴影和扫光，未看到装饰动画。
- 在 1366×768 下首屏可读到两组统计且没有不必要的页面横向滚动；1920×1080 下卡片同排底部对齐，宽度随容器增加。下三分之一留白较多，见遗留项 B1。

## 3. 实际修改文件（第二阶段与本次验收累计）

本阶段新增的源码修正仅发生在 [MedicalRecords.vue](../../ruoyi-web-vue3-ts/src/view/Doctor/MedicalRecords.vue)：让诊断列表占满弹窗内容宽度、固定标签列并保持操作列可见。以下为基于原基线的完整累计清单：

| 文件 | 改动 |
| --- | --- |
| [medical-tokens.css](../../ruoyi-web-vue3-ts/src/assets/styles/medical-tokens.css)（新） | 医疗蓝/白/浅灰 Design Tokens、间距、圆角、表面、字体及 Element Plus 变量映射 |
| [main.ts](../../ruoyi-web-vue3-ts/src/main.ts) | 引入全局 token 样式，位于 Element Plus 样式之后 |
| [BaseLayout.vue](../../ruoyi-web-vue3-ts/src/components/BaseLayout.vue) | 统一顶栏、侧栏、内容画布、紧凑断点、主题下拉与设置入口 |
| [WorkspaceNav.vue](../../ruoyi-web-vue3-ts/src/components/WorkspaceNav.vue)（新） | 三角色共用的 Element Plus 菜单视觉，保留各自配置的路由入口 |
| [UserInfo.vue](../../ruoyi-web-vue3-ts/src/components/UserInfo.vue) | 按当前角色决定账号菜单的“个人主页”去向；退出时调用原有退出接口并清理本地会话；未改守卫/登录校验 |
| [themes.ts](../../ruoyi-web-vue3-ts/src/constants/themes.ts) | 默认使用已有 `ocean` 海洋蓝，不删除八套主题 |
| [theme.ts](../../ruoyi-web-vue3-ts/src/utils/theme.ts) | 配色同步映射 Element Plus 主色及明暗梯度，保留旧变量和主题偏好读取 |
| [DoctorHome.vue](../../ruoyi-web-vue3-ts/src/view/Doctor/DoctorHome.vue) | 原医生菜单改为共用导航；五个原路径未改 |
| [PatientHome.vue](../../ruoyi-web-vue3-ts/src/view/Patient/PatientHome.vue) | 原患者三个入口改为共用导航；路径未改 |
| [AdminHome.vue](../../ruoyi-web-vue3-ts/src/view/Admin/AdminHome.vue) | 原 `adminHome` 子路由动态生成的菜单改为共用导航；仅完成源码核对，运行受管理员账号限制 |
| [Doctor/index.vue](../../ruoyi-web-vue3-ts/src/view/Doctor/index.vue) | 医生首页指标层级、真实数据绑定、ECharts 样式、尺寸响应与无动画化 |
| [Doctor/MedicalRecords.vue](../../ruoyi-web-vue3-ts/src/view/Doctor/MedicalRecords.vue) | 病历弹窗响应式宽度、标签列和控件排版；诊断列表全宽；保存校验使用可 await 的校验结果 |
| [vitest.config.ts](../../ruoyi-web-vue3-ts/vitest.config.ts) | 启用已安装的 Vue 插件以运行新组件测试 |
| [medical-ui.spec.ts](../../ruoyi-web-vue3-ts/src/components/__tests__/medical-ui.spec.ts)（新） | 新组件/主题/布局相关单元测试 |
| [theme-layout.spec.ts](../../ruoyi-web-vue3-ts/src/components/__tests__/theme-layout.spec.ts)（新） | 新主题与布局相关单元测试 |

**没有改动的范围**：后端、`package.json`、两份 lockfile、API 封装、Axios 请求/响应结构、Pinia 业务状态、后端路由/常量路由、权限守卫或授权规则。其余页面的业务实现未全面改造。

## 4. 视觉与页面检查

### 4.1 医生首页：PASS

| 检查 | 实测证据 | 状态 |
| --- | --- | --- |
| 主色和表面 | ocean 类，`--el-color-primary = #0277bd`；页面画布 `rgb(243,246,250)`；卡片 `rgb(255,255,255)`；四张均为轻边框/低阴影、12px 圆角 | PASS |
| 顶栏/侧栏 | 1366/1920 时侧栏实测宽 224px、顶栏高 64px；顶栏从侧栏右缘延伸到视口右缘，选中菜单为首页 | PASS |
| 主次关系 | DOM 顺序及位置：医疗区 `y=172`，可信区 `y=495`；指标标签为“当前预约总数、当前病历总数、区块高度、交易总数” | PASS |
| 对齐 | 1366：首排两指标卡 + 柱状图卡底部均为 `y=475`；1920：宽度 271.6、271.6、936.7，底部同为 475；全宽链上卡在下方 | PASS |
| 真实数据 | `/getAll` HTTP 200 返回 `{ appointment: 1, medicalRecord: 1 }`；`/blockchainInfo` HTTP 200 返回 `{ blockNumber: 0, available: false, transactionCount: 0 }`；页面两组数字分别为 `1/1`、`0/0`，从最新真实响应取数 | PASS |
| ECharts | 两个 ECharts 实例、canvas 有非空绘制像素；自动生成图表可访问性文本；未替换 ECharts | PASS |
| 刷新 | 返回首页并 `reload` 后仍在 `/doctor/index`，重新取数后 1/1、0/0 与 DOM 一致，图表重新渲染 | PASS |

**尺寸与图表响应**

| 视口 | 侧栏 | 横向溢出 | 柱状图容器 / 绘图缓冲宽度 | 环形图容器 / 绘图缓冲宽度 |
| --- | --- | --- | --- | --- |
| 1366×768 | 224px | 无 | 660px / 660 | 940px / 940 |
| 1024×768 | 224px | 无 | 398px / 398 | 598px / 598 |
| 768×1024 | 72px 紧凑模式，5 个菜单项均有图标且可见 | 无 | 容器在视口内、绘制正常 | 容器在视口内、绘制正常 |
| 1920×1080 | 224px | 无 | 934.7px / 935 | 1374px / 1374 |

高度随尺寸没有异常折叠，宽度变化后 canvas 缓冲从 660→398→935、940→598→1374，说明窗口尺寸变化时 ECharts 重算尺寸。没有打印逐像素截图对比，以上为实际 DOM 与绘图状态。

### 4.2 医生记录弹窗的修复：PASS

问题复现：在 1366×768，病历表单的“诊断列表”放在两列描述列表的一个 `:span="2"` 内后，实际与前一项挤在同一行，右侧临床字段旁边只能分到约 286px，诊断表格溢出并被裁切；此前保存校验还曾出现未处理的 Promise 拒绝风险。

修复后实测：

- 弹窗宽 820，左右 273–1093，底部 752，在 768px 高度内；确认/取消底栏固定在可见区域，正文 `overflow-y:auto`，内容可滚动。
- 前两组输入控件宽 263px；备注宽 652px；标签列实测 ≥100px 且不折行。
- 诊断列表独占全宽行：section 左 293、宽 782；内嵌表格左 410、宽 652、右 1062，在 section 和弹窗右缘内；诊断名称、诊断编码、操作列完整可见。
- 空表单点击保存：提示“请先选择要关联的就诊预约”，未发起任何写请求。
- 截图：[修复后表单](evidence/medical-record-dialog-after-fix-1366x768.png)、[空保存提示](evidence/medical-record-empty-save-warning-1366x768.png)。

### 4.3 共享交互与主题：PASS（可登录角色）

- 主题下拉：共八项（清新绿、暖阳橙、优雅紫、海洋蓝、森林绿、日落红、科技蓝、自然棕），当前项海洋蓝；菜单在 1366×768 内完整可见。
- 实际切换清新绿：主色变为 `#4a9e5c`，刷新后仍为清新绿；再切回海洋蓝，主色 `#0277bd`。见[刷新后的清新绿界面](evidence/theme-forest-after-reload-1366x768.png)。
- 设置弹窗：医生账号打开“设置”，含 5 个输入控件，宽 500、底部 472，屏幕内可见，可取消关闭；见[设置弹窗](evidence/settings-dialog-1366x768.png)。
- 病人侧栏仍为“个人信息 / 数据管理 / 病历管理”，医生仍为原五项。没有把角色的菜单配置合并成一份。

## 5. 功能回归记录

### 5.1 医生：核心流程 PASS；既有“健康大屏” FAIL

| 项目 | 结果 | 证据/范围 |
| --- | --- | --- |
| 真实登录、默认落地 | PASS | `demo_doctor`，`POST /login code=200`，落地 `/doctor/index` |
| 首页数据及刷新 | PASS | 真实接口返回与页面一致；刷新后仍为医生首页 |
| 菜单布局与图标 | PASS | 5 项均渲染，当前角色工作台标题为“医生工作台” |
| 个人信息 | PASS | 点击到 `/doctor/info`，选中项和内容切换；原回归的标题数组为空是测试只匹配标题标签的误判，最终按真实路径、选中态和正文核验 |
| 挂号预约 | PASS | `/doctor/appointmentManagement`；1 行真实数据、9 列可读；编辑弹窗打开/关闭，683×462，完整在视口内 |
| 填写病历 | PASS | `/doctor/records`；1 行真实数据；填写弹窗打开、尺寸/列修复、空保存被阻止、取消关闭。本轮未真正保存或更新病历，避免改动演示医疗数据 |
| 账号“设置” | PASS | 菜单点击打开，取消关闭；没有改密码或提交设置 |
| 退出登录 | PASS | 点击退出，真实 `POST /logout code=200`，本地 token 与身份键清理，回到 `/login`；重新访问 `/doctor/index` 跳回登录 |
| 健康大屏入口 | **FAIL（基线既有）** | 菜单可见可点击，但目标无路由，最终 URL `/login`；`HealthDashboard` 仅在 `src/views/HealthDashboard.vue`，不在医生常量路由；未改路由/权限 |

### 5.2 患者：PASS

| 项目 | 结果 | 证据/范围 |
| --- | --- | --- |
| 真实登录、默认落地 | PASS | `demo_patient`，`POST /login code=200`，落地 `/patient/personalInformation`，未改成医生首页 |
| 个人信息及顶栏“个人主页” | PASS | 从顶栏个人主页入口检查，保持 `/patient/personalInformation`，不再跳到医生信息页 |
| 数据管理（挂号预约） | PASS | `/patient/reserveinfo`，选中“数据管理”，页面标题“挂号预约”，1 行真实记录 |
| 预约详情与关闭 | PASS | 打开标题“挂号预约详情”，683×736，底部 752 在屏幕内；正文可滚动；关闭和“打印挂号预约单”按钮都可见；关闭后无弹窗。见[预约详情](evidence/patient-appointment-detail-1366x768.png)。未实际发送打印任务 |
| 挂号表单校验 | PASS | 空表单“确认挂号”返回 5 条真实校验错误，未产生写请求，取消关闭。见[校验提示](evidence/patient-booking-validation-1366x768.png)。未实际提交挂号或取消预约 |
| 我的病历 | PASS | `/patient/myMedical`，选中“病历管理”，标题“我的病历”，1 行真实记录 |
| 病历查看与授权管理 | PASS | “查看”打开“病历详情”819.6×525；“授权管理”打开 956.2×472；均在屏幕内、footer 可见、关闭后无残留弹窗。未修改授权或执行撤权 |
| 退出登录 | PASS | 真实 `POST /logout code=200`，token 与本地身份键清理，回登录页；再访问 `/patient/myMedical` 重定向登录 |

### 5.3 管理员：BLOCKED

真实 `POST /login` 使用现有 `demo_admin / 管理员` 返回 HTTP 200、`code: 403`、提示角色冲突。没有换权限、伪造响应、改数据库或绕过登录。因此以下项目**均未验证，未标记通过**：管理员默认首页、侧栏与菜单展示、用户/角色入口、管理员页面跳转、管理员使用主题/设置、管理员退出。仅在源码层面确认其菜单由原 `adminHome` 路由子项生成并复用 `WorkspaceNav`，这不是运行验证。

## 6. 控制台、网络与接口

最终脚本保存了原始测量结果与错误数组：[final-verification.json](evidence/final-verification.json)。专项主题/设置/退出检查见 [targeted-fix-checks.json](evidence/targeted-fix-checks.json)。

| 范围 | Console error / pageerror / requestfailed / HTTP ≥400 | 说明 |
| --- | --- | --- |
| 医生会话（含尺寸切换、主题菜单、跳转、弹窗、退出） | 0 / 0 / 0 / 0 | 有 Element Plus `el-radio` 的 `label` 作为值弃用警告；Canvas2D 读回建议警告由验收脚本 `getImageData` 计数像素触发，非应用业务错误 |
| 患者会话 | 0 / 0 / 0 / 0 | 有上述 Element Plus 弃用警告；没有接口异常或未处理页面错误 |
| 管理员登录（`demo_admin`） | Console 有“登录错误: error”，由真实 403 登录拒绝触发 | HTTP 响应本身是 200、业务码 403；没有伪造成功或继续访问后台 |
| 管理员登录探针（文档中的 `admin`） | Console 记录一次 Pinia 未激活异常，页面错误/失败请求/HTTP 错误均为空 | 后端业务码 401；`request.ts:175` 的 401 分支调用 `userStore()`，但主入口没有安装 Pinia。该入口与 `request.ts` 均为既有实现，不是 UI 修改造成；详见[遗留缺陷](../ui-phase4/known-issues.md) |

真实成功请求示例：`POST /login` 业务码 200；`GET /getAll` HTTP 200 直接返回预约/病历数；`GET /blockchainInfo` HTTP 200 直接返回区块/交易数及 `available:false`；`GET /getInfo` 业务码 200；`POST /logout` 业务码 200。链上接口提示不可用且两个数为 0，本轮保持原口径展示，没有编造存证数据。

## 7. 工程验证

执行目录：`ruoyi-web-vue3-ts/`。先读取实际 `package.json`，只使用已有脚本和已安装依赖。

| 命令 | 结果 | 原始输出 |
| --- | --- | --- |
| `npm run type-check` | **PASS**，退出码 0，无 TypeScript 诊断 | [typecheck.log](evidence/typecheck.log) |
| `npm test -- --reporter=dot` | **PASS**，3 个测试文件、11 个用例全过；包括已有 `request.spec.ts` 与新增组件测试 | [unit-tests.log](evidence/unit-tests.log)，收尾复测见[最终测试日志](../ui-phase4/logs/final-tests.log) |
| `npm run build-only:prod` | **PASS**，Vite 生产构建成功（约 9.40 秒），仅现有大 chunk 体积提示 | [production-build.log](evidence/production-build.log) |

检查了 `build:prod` 是并行运行 `type-check` 和 `build-only:prod` 的包装命令；本轮分别执行了两个实际子命令并均成功，没有把未执行的命令记为通过。没有新增第三方包、没有 UI 库替换、`package.json` 和 lockfile 无差异。工程校验发生在最后一次源码修正之后。

## 8. 问题分级及处置

### A：必须修复

1. **已修复**：1366×768 医生病历表单双列描述列表挤压输入列、诊断表溢出裁切。已将诊断列表独立成全宽区块并固定标签宽；表格完整显示，底部按钮仍可操作。源码修改仅此处在验收阶段进行。
2. **已修复并验证**：患者账号菜单“个人主页”曾固定跳医生信息页；现依据当前角色路径选择患者个人信息页，医生/患者实际跳转通过，管理员分支仅代码核对。
3. **已修复并验证**：退出曾只清本地而不调用服务端；现调用现有退出 API、清 token、回登录。医生和患者真实退出通过；管理员分支未运行验证。
4. **遗留 FAIL，基线既有，需产品决策**：医生“健康大屏”无注册路由且该视图不是真实数据接入。本轮没有擅自改路由或修改数据，也不能以它作为升级通过项；若要求所有入口可用，应单独立项确认目标页与数据来源。

### B：建议处理，不阻塞已验证界面

1. 1920×1080 时内容卡片在 `y≈735` 结束，下面约 345px 是画布留白；横向响应正确，但可考虑后续调整宽屏垂直节奏或图表高度。
2. 患者预约详情仍是原来的“单据预览”样式（内部蓝色标题、卡片套卡片），其余非首页业务页也保留较多旧装饰；功能、弹窗内有滚动、footer 可见。这些是第四阶段逐页收敛的内容，本轮未扩大改动范围。
3. 登录页的 Element Plus 弃用警告可在后续维护中单独清理；本轮不为消除警告改变登录逻辑或范围。

### C：本轮不处理

- 真实挂号、创建/更新/删除病历、授权变更、实际打印等会改变业务数据的操作，仅验证入口、弹窗、校验、读展示和未提交副作用为零，不把未执行写入冒称通过。
- 管理员账号授权冲突、健康大屏是否保留/接真实数据、链上数据可用性属于需运维或产品决策的事项，不通过前端硬编码、放宽权限或改 API 处理。
- 收尾探针暴露的 Pinia 未安装问题会影响认证失败/过期分支，需单独修复登录基础设施并做回归；为保持本次 UI 范围及不改登录权限逻辑，仅登记，不夹带进视觉改造。

## 9. 最终结论与下一步

当前 UI 改造在**已实测的医生首页、共享导航与主题、医生/患者主要回归路径**达到预期，工程门禁通过。收尾后旧的 2 个脚本文案假 FAIL 已消除。**整体仍为 BLOCKED，不是整体 PASS**：管理员无法真实登录导致该角色零运行证据，链上验真没有可信回执，另有基线既有且需产品确认的健康大屏入口故障及 401 错误分支缺陷。

进入第四阶段前：请提供可用且权限匹配的管理员测试账号（无需提供明文到仓库，配置到本地安全测试环境即可），并确认“健康大屏”是移除入口、注册并落实真实页面，还是保留为已知遗留。不要为了验收修改权限或直接复用第二阶段的静态检查。
