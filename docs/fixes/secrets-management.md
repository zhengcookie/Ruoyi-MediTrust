# 密钥与配置安全管理

> 对应 #1 复盘「应该做」第 8 项。
> **重要：本仓库是公开的，私钥自 2025-04-10 首次提交即已公开。**

## 一、已经做了什么

### 1. 私钥与证书移出版本库

| 文件 | 原状态 |
| --- | --- |
| conf/ca.crt | 被跟踪 |
| conf/node.crt | 被跟踪 |
| conf/node.key | 被跟踪 |
| conf/sdk.crt | 被跟踪 |
| conf/sdk.key | 被跟踪 |
| account/*.pem（3 个） | 被跟踪 |

用 `git rm --cached` 解除跟踪，**磁盘文件保留**，并在 `.gitignore` 中忽略。

### 2. 明文密码改为环境变量注入

| 位置 | 原值 | 现在 |
| --- | --- | --- |
| application-druid.yml 数据源密码 | 硬编码弱口令（<REDACTED>） | `${DB_PASSWORD:changeme}` |
| application-druid.yml 监控页密码 | 硬编码弱口令（<REDACTED>） | `${DRUID_PASSWORD:changeme}` |
| application.yml JWT secret | 硬编码可猜字符串（<REDACTED>） | `${JWT_SECRET:...}` |

**验证**：改完后启动后端，登录返回 200，无数据库连接错误。

### 3. 启动方式（必须设置环境变量）

```powershell
$env:DB_PASSWORD='<向运维索取>'
$env:DRUID_PASSWORD='<向运维索取>'
$env:JWT_SECRET='<用 openssl rand -base64 48 生成>'
$env:JAVA_HOME='C:\Program Files\Java\jdk-11.0.2'
cd HRIP_Backend_match
& "$env:JAVA_HOME\bin\java.exe" -jar ruoyi-admin\target\ruoyi-admin.jar
```

> 未设置时回落到 `changeme` / 占位串，本地会连不上库——这是刻意的，避免默认弱口令上线。
>
> **本文件不记录任何真实凭据。** 需要实际启动时向仓库维护者索取。

## 二、还没做，且必须做：轮换

**只移出仓库不等于安全。** 这些私钥在公开仓库历史里已存在 8 个月：

- `sdk.key`、`node.key`：自 d8c2b2f（2025-04-10）起
- 任何克隆过仓库的人都持有这些私钥
- 从当前版本删除**不会**使历史提交里的副本消失

所以必须轮换。轮换的代价分三档：

### 档位 A：数据库密码（最简单，建议先做）

1. MySQL 改 `root` 密码
2. 把新密码放进 `$env:DB_PASSWORD` 或系统环境变量
3. 重启后端验证

影响：仅本机，无停机风险。

### 档位 B：JWT 签名密钥（中等）

1. 生成 32+ 字节随机串
2. 设为 `$env:JWT_SECRET`
3. 重启后端

影响：**所有已签发的 token 立即失效**，用户会被强制重新登录。

### 档位 C：FISCO 证书与账户私钥（最重，需停机）

涉及：
- `conf/` 下的 ca.crt / node.crt / node.key / sdk.crt / sdk.key
- `account/` 下 3 个 `*.pem`（链上账户私钥）

**注意**：node.key 是 FISCO 节点的私钥，不属于后端。轮换它等于重建节点，
而节点重建会丢失链上全部数据（当前区块高度 6，含 zheng/testdoc 记录）。

因此这一档需要先决定：**是接受重建链、重新注册用户数据，还是仅轮换 sdk.crt/sdk.key 与。pem 账户密钥**。

> 我的建议：优先轮换 sdk 证书与账户私钥，保留 node.key 不动（除非确认节点私钥泄露有实际滥用）。

## 三、为什么没顺手清历史

重写 git 历史（filter-repo / BFG）可以让旧提交里的私钥消失，但：

1. 会改写所有提交哈希，**破坏所有已克隆的仓库**，协作者必须重新克隆
2. 已经泄露的内容可能已被爬取/镜像，改写历史无法追回
3. 对公开仓库，轮换密钥才是根本解法，清历史只是补充

如果仍要做，建议在轮换完成后单独执行，并提前通知所有协作者。
