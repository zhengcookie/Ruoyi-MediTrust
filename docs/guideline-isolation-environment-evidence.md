# 指南原型隔离环境基线证据（Issue #145）

- 核验日期：2027-01-02（Asia/Shanghai）
- 范围：只核验仓库内指南原型的离线测试构造、启动边界与可得证据；不启动默认 Spring Boot 应用，不连接数据库、Redis、区块链、证书或外部模型。
- 依据：原始 T0 条款见 [`guideline-t0-t10-acceptance-baseline.md`](guideline-t0-t10-acceptance-baseline.md) 附录 A；当前逐项判断见其 T0 节。本文不是生产环境隔离证明。

## 可复核证据

| 检查 | 证据 | 能证明什么 | 不能证明什么 |
| --- | --- | --- | --- |
| 隔离浏览器测试配置 | [`ruoyi-web-vue3-ts/e2e/GUIDELINE-ISOLATED.md`](../ruoyi-web-vue3-ts/e2e/GUIDELINE-ISOLATED.md#L1-L25)：测试 bridge/Vite 绑定 127.0.0.1:51971/51972；浏览器仅允许目标 Vite；服务使用独立 Spring MockMvc 测试上下文；指南文档只驻留进程内存 | 按文档运行时，测试路径不启动生产应用，且脚本层拒绝非允许的浏览器请求 | 不是 OS 防火墙或其他进程的出口限制；测试身份可伪造；不代表真实登录、Redis 或生产授权链 |
| 独立测试模块 | [`HRIP_Backend_match/guideline-mvc-test/pom.xml`](../HRIP_Backend_match/guideline-mvc-test/pom.xml#L5-L15)：模块包含 `ruoyi-common`、Spring MVC/Test、JUnit 依赖；§12–13 把 admin/system/framework 源目录加入测试源码，并通过 `testIncludes` 过滤指南相关源。该测试模块没有调用生产启动入口 | 该模块的定向测试不需要启动生产 Spring Boot 服务 | 不能推断其他测试或默认应用启动也不会访问基础设施 |
| 既有定向运行记录 | [`guideline-t0-t10-acceptance-baseline.md`](guideline-t0-t10-acceptance-baseline.md) §3（2027-01-01）：隔离 MockMvc 1/1、Factory 回环离线脚本通过；浏览器 5 项 PASS；记录环境与命令 | 该日期、该 checkout 上的有限测试曾成功 | 不是本轮重跑结果；不证明当前 HEAD 全量测试或生产环境状态 |
| 本轮 Maven 复测探测（2027-01-02） | 尝试的测试命令：`D:\tools\apache-maven-3.9.9\bin\mvn.cmd -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test`；预检 `Test-Path 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd'` 为 `False`，`Get-Command mvn,mvn.cmd -All` 无结果，PATH 无可执行 Maven；Java 为 `11.0.2` | 证明本轮执行环境未提供指定 Maven 3.9.9，因此测试命令没有启动 | **不是测试失败，也没有本轮测试结果**；未用其它 Maven 版本替代 |
| 密钥/模型默认边界 | 同一基线 §5 T0；Factory 演示读取服务端环境变量且默认关闭/无密钥不可用，普通 API 无模型时返回 `MODEL_UNAVAILABLE` | 缺少有效配置时不会把缺配置伪装为成功回答（以记录的代码/测试为据） | 本轮未读取环境变量值、密钥、配置文件内容或尝试外发；不证明真实外部目标的网络隔离 |
| 工作区状态 | 本轮 `git status --short` 显示 `?? factory-model-config.example.ps1` | 该本地样例未跟踪且不属于本次证据或提交 | 不读取、不输出、不提交其内容；不能据此宣称机器上无其他凭据 |

## 核验结论

1. 本轮为文档、配置静态核验及 Maven 可用性探测，没有运行服务或测试，也没有发起任何数据库、Redis、链、证书、密钥、真实模型网络操作；因此不改变现有数据或链状态。
2. 仓库已有的指南隔离测试明确采用内存服务/独立 MockMvc 上下文，生产数据源与链不在该测试路径中；浏览器约束只是进程/脚本级。
3. 测试上下文注入的身份不是生产认证；不能把这些测试结果描述成真实身份验证、撤权验证、OS 级沙箱或生产隔离。
4. 原始 T0 包含启动日志或配置检查、独立配置/文件/索引目录等要求；当前记录没有实际启动配置检查，原型也没有持久化配置/资料/索引目录，故 **T0 仍为部分完成**。
5. 既有库与链环境差异未核验；按 #143 的硬约束保持不连接、不初始化、不迁移、不重置、不修改。任何需要真实登录、出口控制、密钥注入/代理日志或生产配置检查的验证，须在另行获准且隔离环境明确后进行，归 #152 等后续范围。

## 验收状态

- [x] 记录隔离环境、既有测试方法及可得的不连接数据库/链证据，并列出未覆盖边界。
- [x] 明确测试身份与进程级网络限制不等于真实认证或生产隔离。
- [ ] 当前分支独立 MockMvc 复测：未执行，原因是当前执行环境找不到 Maven 3.9.9；需在具备该版本的环境重跑。
- [ ] 原始 T0 的完整验收：仍未通过；本文没有把部分测试证据扩大为完整验收。
