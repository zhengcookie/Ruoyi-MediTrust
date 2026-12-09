# 仓库卫生基线：.gitignore + 后端测试基础设施

> 对应 issue #1 复盘中的「必须做」第 1、2 项。
> 状态：已完成并验证；文件变更已暂存，**尚未 commit**。

## 1. 新增 .gitignore

| 类别 | 规则 |
| --- | --- |
| Java 构建 | target/ 、 *.class |
| Node | node_modules/ 、 dist/ 、 coverage/ |
| 临时工装 | build/ 、 .workbuddy/ |
| 日志 | *.log 、 logs/ |
| IDE | .idea/ 、 *.iml 、 .vscode/ |
| 本地库备份 | HRIP_Backend_match/sql/meditrust_backup_*.sql |

> 结构脚本（meditrust-chain.sql 等）保留入库，只忽略带时间戳的整库备份。

## 2. 移出版本库

| 内容 | 数量 | 说明 |
| --- | --- | --- |
| */target/** | 69 | 原本入库的构建产物，含陈旧 mapper 影子副本 |
| HRIP_Backend_match/node_modules/** | 1092 | 大量第三方包源码/类型文件 |
| **合计** | **1161** | 全部用 git rm -r --cached 解除跟踪 |

**关键：磁盘文件未被删除**，git rm --cached 只解除跟踪。已核对 ruoyi-admin/target/ruoyi-admin.jar.original 大小前后一致（139094 字节）。

### 关于陈旧的影子副本

复盘提到的 target/classes/mapper/system/InfoMapper.xml 与源文件不一致的问题，本次构建后已自动同步（mvn process-resources 覆盖）。
**根因是它被入库**：入库的旧副本会让人读到过期 SQL。现在既不在版本库，重建也会刷新。

## 3. 后端测试基础设施

### 版本选择（有依据，非随手填）

| 依赖 | 版本 | 为什么 |
| --- | --- | --- |
| junit-jupiter | 5.7.2 | 与 spring-boot-dependencies 2.5.15 管理版本一致，避免错配 |
| mockito-core / -junit-jupiter / -inline | 4.5.1 | **Mockito 5.x 要求 Java 11+，本项目 target 是 1.8** |
| byte-buddy / byte-buddy-agent | 1.12.22 | **必须显式抬版本**，见下 |
| maven-surefire-plugin | 3.2.5 | 默认老版本不识别 JUnit 5，测试不会被收集 |

### 踩到的两个真坑（都已修）

**坑 1：Spring Boot BOM 把 byte-buddy 压到 1.10.22。**
Mockito 4.5.1 需要 1.11+，否则 MockMaker 插件加载失败：

```
java.lang.IllegalStateException: Failed to load interface org.mockito.plugins.MockMaker
```

解决：在 dependencyManagement 里显式声明 byte-buddy 1.12.22。

**坑 2：surefire 默认版本不收集 JUnit 5 用例。**
表现为 Tests run: 0 但构建 SUCCESS——**假绿**，比直接报错更危险。

### 回归测试

位置：ruoyi-system/src/test/java/com/ruoyi/system/service/impl/LoginIdContractTest.java

| 用例 | 断言 |
| --- | --- |
| info 表查不到链上 userId | 返回 401，**不得抛 NPE** |
| 链上查不到该用户（getUserId=0） | 返回 401 |
| 密码不符 | 返回 401（确认没为修 bug 放松校验） |
| ID 对齐 | 返回 200 |

用 mockito-inline 的 MockedStatic 拦截 MedicalPlatform.load（静态工厂），
这样测试驱动的是**真实 login 代码路径**，不是浅层替身。

### 变异验证（证明测试会红）

把 BlockServiceImpl 里的 if (info == null) 判空删掉后重跑：

```
Tests run: 4, Failures: 1
LoginIdContractTest.loginReturns401WhenDbRowMissing:81
  ==> Unexpected exception thrown: java.lang.NullPointerException
```

恢复正常后 4/4 通过。**测试确实能抓住 #1**，不是摆设。

## 4. 验证结果

```
mvn test（全模块 7 个）
[INFO] ruoyi-system ... Tests run: 4, Failures: 0, Errors: 0
[INFO] BUILD SUCCESS
```

## 5. 运行方式

本机 mvn 不在 PATH。可用 wrapper 缓存里的 Maven：

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-11.0.2'
$MVN='C:\Users\ZHENG\.m2\wrapper\dists\apache-maven-3.9.10-bin\53h08a94dg6djh6umvruv7q564\apache-maven-3.9.10\bin\mvn.cmd'
cd HRIP_Backend_match
& $MVN test
```

> 建议后续在仓库根加 mvnw（Maven Wrapper），省掉这条路径依赖。

## 6. 未解决 / 后续

- **本次改动尚未 commit**。
- 复盘里提到的敏感文件仍被跟踪：conf/node.key、conf/sdk.key、account/*.pem、application-druid.yml 明文密码。本次**未处理**——移出版本库后还需轮换密钥，属独立任务。
- 本测试只覆盖「查不到行不崩」；「注册时把链上 id 写进 info 表」需要真实 MySQL 才能验证，不在单测范围内。
