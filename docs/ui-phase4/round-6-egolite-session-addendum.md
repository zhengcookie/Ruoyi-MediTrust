# 第四阶段补充：ego lite 会话失效复验

时间：2026-12-23 20:29–20:31（Asia/Shanghai）。环境：本机前端预览 `http://localhost:5173`、真实后端 `:8085`、Redis `127.0.0.1:6379`（本轮由本地既有配置启动，未持久化旧会话）。目的：按用户要求继续用 ego lite 验证真实页面、接口及遗留项。

## 1. 现场与原因

- 启动 Redis 前没有 `redis-server` 进程、6379 无监听；使用 `D:/tools/redis/redis-meditrust.conf` 启动后 `PING` 返回 `PONG`，一键预检退出 0。
- 首次读取 ego lite 现有标签页时仍显示 `/patient/myMedical`，正文还是 17 份病历及审计记录等**旧页面状态**。该状态不能当成 Redis 恢复后的有效登录证明。
- 随后在 ego lite 当前页真实刷新两次；每次自动发出的三个 GET 均为 HTTP 200，但响应体是业务 `code: 401`，提示 `认证失败，无法访问系统资源`。页面未跳转登录，仍停在 `/patient/myMedical`，列表显示 `No Data`、`Total 0`，出现 `加载审计记录失败` 提示。
- 实际 GET：`/prod-api/getInfo`、`/prod-api/getMedicalRecordList`、`/prod-api/my/auditLogs?pageNum=1&pageSize=10`。没有 POST/PUT/DELETE；没有改接口、注入响应或绕过权限。
- 启用 Runtime 事件后再次真实刷新，控制台依次出现 `登录状态已过期`、`获取病历失败 TypeError: Cannot read properties of undefined (reading '_s')` 以及未处理的 TypeError 异常。异常来自打包入口的请求/状态处理，与[既有缺陷记录](known-issues.md#2-401-失败分支触发-pinia-未激活--pre-existing--未修复)的 401/Pinia 上下文缺陷一致；未修改认证代码。
- 当前 Redis 已启动、后端与前端可达，但**旧登录凭据不再代表有效会话**。该 401 不是本次 UI 样式引起的视觉回归，也不是后端整体不可用。

## 2. 结论与恢复方式

- **ego lite 会话有效性：FAIL（会话已因 Redis 重启失去有效登录态）**。此前 20/20 项患者只读 PASS 保留为 Redis 重启前的历史结果，不能作为当前有效会话的证据。
- **当前已观察到的页面与接口：数据读取不可用（业务 401）**；因此当前无法继续基于该会话验证 ECharts、验真回执、授权或任何写流程。链上验真本轮未到达可发起验真的页面状态，仍为未验证。
- 为恢复验证，已将同一个 ego lite 页面导航到真实登录页 `/login`。未填写、猜测、读取或修改任何账号密码/验证码，未尝试跳过登录或手写 token。登录页表单为空，等待用户在该窗口手动登录。

## 3. 证据

- [ego lite 业务 401 后的患者页面截图](evidence/egolite-expired-session-864x842.png)（864×842，真实截图，未重绘）。
- 复验原始响应：三个 GET 的脱敏状态与业务码：401/401/401，HTTP 状态均 200；上述控制台文本由 ego lite Runtime.enable 后真实采集。
- 未修改产品源码或后端；本补充仅记录运行验证结果。若要进一步验收，请用户在 ego lite 窗口完成登录后告知，再以新会话从头检测真实接口数据和相应角色页面。
