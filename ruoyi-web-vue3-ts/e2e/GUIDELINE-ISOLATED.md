# 规范问答隔离浏览器测试

仅供演示。测试身份和规范内容均为虚构，角色可伪造，不是真实认证，也不是临床建议。页面使用实际 Vue 组件，通过仅监听 127.0.0.1 的 Vite 代理和测试 bridge 调用真实 GuidelineController、GuidelineService 与测试用 Spring MockMvc 上下文。文档只在该进程内存中保存；不启动生产应用，也不使用真实 DB、Redis、区块链或 8085。模型未配置，演示回答是字符串匹配替身。

## 前提与运行

从仓库根目录运行。需 JDK 11+、Node.js、前端 `node_modules`、`e2e/node_modules` 和 Playwright Chromium。先按照后端 Maven 项目运行 GuidelineMvcTest，使 `target/test-classes` 与 `target/surefire-reports/TEST-com.ruoyi.test.GuidelineMvcTest.xml` 存在且 classpath 反映当前机器。依赖缺失时请按项目既有说明准备；本测试本身不会下载依赖。

```powershell
node ruoyi-web-vue3-ts/e2e/guideline-isolated.cjs
```

若当前 Playwright 版本自带浏览器未安装，可显式指定本机已有的兼容 Chromium，例如：

```powershell
$env:HARNESS_CHROMIUM = 'C:\path\to\chrome-headless-shell.exe'
node ruoyi-web-vue3-ts/e2e/guideline-isolated.cjs
Remove-Item Env:HARNESS_CHROMIUM
```

脚本检查固定端口 51971、51972 均可绑定后启动并关闭自己的 bridge 和 Vite，不会接管已占用端口；如端口冲突，先停止占用程序或稍后重试。bridge 类编译到独立临时目录并在退出时移除。非正常强制终止进程时操作系统可能保留子进程或临时目录，需手动清理。

浏览器请求仅允许 Vite 的 `http://127.0.0.1:51972`，其余 HTTP 请求中止并导致测试失败；禁用 service worker 和 Chromium 背景联网，并检查 WebSocket 目标。Vite 的唯一测试 API 代理指向 `127.0.0.1:51971`。这些是测试进程层约束，不是操作系统防火墙或对第三方进程的网络隔离保证。

测试覆盖管理员导入并显示、医生未配置模型、演示回答和精确原文引用、无依据、患者请求 403 拒绝。测试用 MockMvc 安全上下文不等于生产登录、网络边界或数据库集成测试。
