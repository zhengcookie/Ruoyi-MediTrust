# 虚构规范问答原型

仅供软件演示，不是医疗建议或临床决策工具。不要输入患者、个人或机密信息。示例规则、来源和版本均为虚构内容，不代表真实规范。演示模式仅提取原文，不判断其医学正确性；默认没有接入真实模型。

## 安全复现

不启动默认后端：它可能连接项目配置中的数据库或区块链。下面的测试直接构造内存服务和角色快照，不启动 Spring HTTP 服务，不验证真实 HTTP 安全过滤链，也不访问数据库或区块链。在仓库根目录的 PowerShell 中执行本机已验证的离线 MockMvc 测试：

```powershell
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test
```

本机使用 Java 11 和 Maven 3.9.9，测试结果为 1 项通过。`guideline-mvc-test/pom.xml` 是独立 POM，不是完整后端的 reactor 构建。它依赖 Maven 本地仓库中的 `com.ruoyi:ruoyi-common:3.8.7`，以及已缓存的其他依赖和插件。换机器时须先具备这些本地依赖，或调整 Maven 路径；离线模式不会下载缺失依赖。

MockMvc 测试通过测试上下文启用方法级权限检查，并直接注入匿名、患者、医生和管理员身份。它验证管理员导入、医生问答及引用字段、无依据和模型不可用时的拒答，以及这些身份的允许或拒绝。测试没有启动真实 HTTP 服务或生产安全过滤链，不能证明真实登录、令牌校验和生产授权链有效。另有仅用于本机的浏览器测试桥接服务，调用同一测试上下文的真实控制器和服务，但身份由可伪造的测试请求头提供，不能证明真实登录或生产认证链。操作步骤见 `HRIP_Backend_match/guideline-mvc-test/browser-harness/README.md`。

测试使用虚构资料 `Unrelated first paragraph.\n\nBlue flower is made of paper.` 和查询 `blue flower`，断言返回第二段及其原文引用。匹配会先去掉有限的固定中文问句前后缀，再进行忽略大小写的连续字符串匹配；它不是语义检索或分词，不能处理任意自然语言问题，更不是完整 RAG。标题匹配不作为依据。没有匹配时返回 `NO_EVIDENCE`，默认模型缺失时返回 `MODEL_UNAVAILABLE`，引用不匹配时返回 `INVALID_CITATION`。这些状态不能证明回答正确或依据充分。

管理员可通过 `POST /medical/guidelines` 导入带 title、source、version、content 的 JSON；医生可通过 `POST /medical/guidelines/qa` 提交 `{"question":"blue flower","demo":true}`；管理员可列出和停用文档。演示需要已有认证系统及对应角色，不应为了复现而连接真实后端。内存只在进程存续期间有效，不保证多实例一致。角色检查基于登录快照，撤权后现有令牌可能不会立即更新。

实际产品尚缺真实规范、真实模型、临床验证和真实 HTTP 认证授权链验证。服务限制为最多 100 个文档，正文最多 100000 字符，问题最多 500 字符；重启会清空内存。浏览器针对导入和问答关闭了重复提交缓存，但其他日志、代理和客户端组件仍可能记录数据，故禁止使用敏感信息。
