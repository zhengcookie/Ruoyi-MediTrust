# V2 合约部署与治理运维手册（#129）

> 面向：把 `MedicalEvidenceV2`（HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/contract/MedicalEvidenceV2.sol）部署到 FISCO BCOS 2.x 链，建立“新热账户 + 医生公钥白名单”，并把 V2 以 `PREPARING` 登记进合约登记表。
> 不在本手册范围：把线上写路由从 V1 切到 V2（#130：registry 驱动路由）。本票完成后 `medical_contract_registry` 里 V2 是 `PREPARING`，`ACTIVE_WRITE` 仍是 V1，线上网关仍按 `FISCO_EVIDENCE_ADDRESS`（V1）写入/读取；严格验真逻辑不变。

## 1. 先看结论：一次 V2 上线要做什么

| 步骤 | 命令 | 密钥在哪 | 写链/写库 | 幂等性 |
|---|---|---|---|---|
| 1 生成本地热账户 | `generate-hot-account --out=<外部目录>/hot-account.pem` | 口令只从 env `FISCO_ACCOUNT_PASSWORD` 读 | 不写链，只写本地文件（POSIX 0600） | 文件已存在则只解密校验，`created:false`，绝不覆盖 |
| 2 预览热地址 | `hot-address --pem=<...>` | 同上 | 无 | 纯读 |
| 3 离线部署 V2 | `deploy --state=<state.json>` | env `FISCO_OWNER_PRIVATE_KEY`（仅离线运维机） | 部署合约，写本地 state | state 已存在 → `deployed:false` 跳过，绝不重复部署 |
| 4 治理（白名单） | `govern --state=<state.json> [--doctors-file=<keys.txt>]` | env `FISCO_OWNER_PRIVATE_KEY` + 热账户口令 env | 仅把新热账户加进 `submitters`+登记医生公钥（已登记则跳过）；读回链上状态确认 | 重跑不发交易，只输出 `submitterAlreadyAllowed:true` / `doctorKeysRegisteredNow:0` |
| 5 登记 PREPARING | `register --state=<state.json>` | env `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 只写 `medical_contract_registry`；不动 `ACTIVE_WRITE` | 同地址重跑 → `action:UPDATED` 仅刷新元数据；绝不改 role |
| 6 配运行时 env + 预检 | 见 §5 | 热账户加密 PEM 路径 + 口令 env | 无 | 预检可反复跑 |
| 7 吊销医生公钥（按需） | `revoke-doctor --state=<state.json> --pubkey-file=<one-key.txt>` | env owner 私钥 | `revokeDoctorKey(pubkey)` | 已吊销 → `alreadyRevoked:true`，不发交易 |
| 8 回滚路由（按需） | `rollback --v1-address=0x...` | env DB 凭据 | 单事务：V2 行 → `READ_ONLY`，V1 行 → `ACTIVE_WRITE`，保留所有行 | 重跑结果相同（V1 仍 ACTIVE_WRITE，V2 仍 READ_ONLY） |

**冗余保护**：整个过程中 `FISCO_EVIDENCE_ADDRESS` 等 V1 配置保持不变；回滚不删 V2 记录、不删 V2 历史证据，也不改已上链数据。

## 2. 前置条件

- JDK 11（`java` 可用）；Maven 3.9.x；MySQL 8 客户端/JDBC（只有 `register`/`rollback` 需要 DB）。
- 已执行 1A/1B 的数据库迁移（`sql/upgrade_evidence_v2*` 等，见 #118 规格），`medical_contract_registry` 已存在且群组有 V1 的 `ACTIVE_WRITE` 行；`medical_user_profile` 有 `sign_pub_key` 列。
- 拿到 FISCO 链的 **外部 SDK 证书目录**（`ca.crt`、`sdk.crt`、`sdk.key`），例如 `HRIP_Backend_match/secrets/fisco/conf`（gitignored）。证书是链的信任锚，**绝不进入 `src/main/resources` 或 jar**；目录位置只通过 `FISCO_CERT_PATH` 或 `--cert-path` 指定。
- 一个离线保管的 **owner 私钥**（合约部署者/管理员，64 位十六进制，不带 `0x` 或带 `0x` 均可规范化；放进环境变量 `FISCO_OWNER_PRIVATE_KEY`，只在部署/治理/吊销时离线使用，**绝不写进后端运行时 env**）。
- 新热账户：**绝不使用**仓库历史的任何 `0Admin_key_*.pem` / `console/account/ecdsa/*.pem` 明文账号，也绝不使用曾泄露的地址（`0xb4f940e971b07ba2182176b6b068ad8aeb59aa42`、`0xcb0e110725aabbeb9a4c889a6c87e0c92b62a9ba`、`0x0f040e080dcb332c3653e66216466c3874879330`、`0xbc4cba3f58a2bf623675ae567e5f8fd1a81dcc02`）。`govern` 在治理后会逐个读 `submitters(旧地址)` 并断言为 `false`。

### 2.1 构建运维 CLI（一次）

在 `HRIP_Backend_match/` 下执行（离线环境加 `-o`）：

```powershell
# 1) 编译包含新运维类的 ruoyi-system 及依赖模块（CI/干净工作区先不带 -o 做一次依赖解析）
D:\tools\apache-maven-3.9.16\bin\mvn.cmd -o -pl ruoyi-system -am test-compile
# 2) 取运行依赖 jar 列表（在 ruoyi-admin 模块写 target\v2-ops.classpath；该模块依赖 ruoyi-system，含 mysql JDBC 驱动）
D:\tools\apache-maven-3.9.16\bin\mvn.cmd -o -pl ruoyi-admin dependency:build-classpath "-Dmdep.outputFile=target\v2-ops.classpath"
```

`v2-ops.classpath`（`ruoyi-admin/target/v2-ops.classpath`）是依赖 jar 列表；把编译产物目录放在最前面即可运行 CLI。PowerShell 里可以设一个函数（当前目录 `HRIP_Backend_match/`）：

```powershell
function v2ops {
  $cp = "ruoyi-system\target\classes;ruoyi-admin\target\classes;" + (Get-Content -Raw "ruoyi-admin\target\v2-ops.classpath").Trim()
  & java -Dfile.encoding=UTF-8 -cp $cp com.ruoyi.system.ops.V2GovernanceCli @args
}
```

> FISCO SDK 通过 SLF4J/Logback 打日志；不指定配置时可能输出大量 `DEBUG` 噪声。可以在 `java` 前加 `-Dlogback.configurationFile=<只输出 ERROR 的 logback.xml>`，或把 stderr 重定向到文件；JSON 结果在 stdout，错误是 stderr 的 `[v2-ops] ERROR: <异常>: <消息>` 且退出码 1。
> 所有选项接受 `--name=value` 或 `--name value`。**选项里不接受任何私钥或口令**：`FISCO_OWNER_PRIVATE_KEY`、`FISCO_ACCOUNT_PASSWORD`、`DB_PASSWORD` 只从环境变量读取（传了也不会被当成口令/私钥使用）。

## 3. 加密热账户 PEM 格式（MEDITRUST HotAccountPem v1）

FISCO SDK 2.9.1 的 `pem` 账号加载器会忽略口令、接受明文 PKCS#8，因此 #129 给后端热账户定义了独立的加密格式（实现：`ruoyi-system/.../service/blockchain/HotAccountPem.java`）：

- 文件外壳：首行 `-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----`，末行 `-----END MEDITRUST ENCRYPTED EC PRIVATE KEY-----`，**中间是一行 JSON 信封原文**（不是 Base64/PKCS#8；仅 `salt`、`iv`、`ciphertext` 三个字段各自是 Base64）。**只有这种 armor 会被接受**；SDK 的 `-----BEGIN PRIVATE KEY-----` 明文 PEM 会被明确拒绝并报“不是受支持的 MediTrust 加密 PEM……拒绝加载明文私钥”。
- JSON 信封字段：`{version:1, kdf:"PBKDF2WithHmacSHA256", iterations:210000, cipher:"AES-256-GCM", salt, iv, ciphertext}`。
- 密钥派生与加密：口令 UTF-8 → PBKDF2-HMAC-SHA256（16 字节随机 salt，210000 次迭代）→ 256 位 AES 密钥；AES-256-GCM，12 字节随机 IV，128 位 tag，固定 AAD `MediTrust hot account key v1`；明文是 secp256k1 私钥的 PKCS#8 DER。
- 口令错误、密文/信封被篡改、版本/参数不支持都会解密失败（不泄露口令或私钥）；口令永不落盘、永不打印。
- `generate-hot-account` 新建文件要求口令至少 12 个字符（读取旧文件只要求非空）；新文件以 `CREATE_NEW` 独占创建（不覆盖已有文件），POSIX 下 0600，Windows 请自行用目录 ACL 限制访问。
- Windows 上建议把 PEM 放在 `HRIP_Backend_match/secrets/fisco/account/`（gitignored）等外部目录；不要放进 `ruoyi-admin/src/main/resources`。

## 4. 步骤详解

### 4.1 生成/确认新热账户并导出地址（不写链）

PowerShell 示例（口令只进会话环境变量，不写历史文件；建议用密钥库或交互式读取）：

```powershell
$env:FISCO_ACCOUNT_PASSWORD = Read-Host -AsSecureString | ConvertFrom-SecureString -AsPlainText
$external = 'D:\meditrust-secrets\fisco'   # 外部 gitignored 目录；按实际环境替换
v2ops generate-hot-account "--out=$external\hot-account.pem"
# => {"path":"...","created":true,"address":"0x...","message":"已生成新的受口令保护热账户 PEM ..."}
v2ops hot-address "--pem=$external\hot-account.pem"
# => {"address":"0x...","path":"..."}
```

重跑 `generate-hot-account`（文件已存在）：只验证能用当前口令解开，输出 `created:false` 与同一地址，不覆盖、不换 key。若口令不对则报错退出（不会创建/覆盖/输出密钥）。

### 4.2 离线部署 V2（owner）

在**持有 owner 私钥的离线运维机**上设置 `FISCO_OWNER_PRIVATE_KEY`（64 位 hex）；部署需要的链连接信息：

```powershell
$env:FISCO_OWNER_PRIVATE_KEY = '<owner 私钥，仅离线机，64 hex>'
$env:FISCO_CERT_PATH = 'D:\meditrust-secrets\fisco\conf'  # 外部 SDK 证书目录 ca.crt/sdk.crt/sdk.key
$env:FISCO_NODES     = '127.0.0.1:20200'                     # 节点列表，逗号分隔
$env:FISCO_GROUP_ID  = '1'
$external = 'D:\meditrust-secrets\fisco'
v2ops deploy "--state=$external\v2-state.json"
```

也可以 `--cert-path=...`、`--peers=...`、`--group=...` 覆盖 env。`deploy` 会：用 owner 部署 `MedicalEvidenceV2` → 校验交易回执 `status==0x0` → 读链上运行时字节码 `getCode` → `codeHash=0x + keccak256(runtimeCode).hex`（64 位小写）→ 读回 `owner()` 必须等于部署者地址 → 原子写 state 文件（POSIX 0640，Windows 由目录 ACL 限制；**state 只记地址/交易哈希/区块号/代码哈希与时间，不存任何私钥或口令**）。state 已存在时直接返回 `deployed:false`，不会二次部署。

### 4.3 治理：白名单只加新热账户，登记医生公钥（owner）

医生公钥清单文件 `doctors.txt`：**每行一个 Base64 X.509 (SubjectPublicKeyInfo) EC 公钥**（即数据库 `medical_user_profile.sign_pub_key` 的值），`#` 开头为注释，空行忽略，重复自动去重；非 Base64/非 EC 公钥/超过 256 字节会报错。可用 SQL 导出已注册医生的公钥后再人工复核：

```sql
SELECT DISTINCT sign_pub_key FROM medical_user_profile
 WHERE medical_role = 'doctor' AND sign_pub_key IS NOT NULL AND sign_pub_key <> '';
```

```powershell
$env:FISCO_ACCOUNT_PASSWORD = '<热账户口令>'
$env:FISCO_ACCOUNT_FILE_PATH = "$external\hot-account.pem"   # 也可用 --hot-pem 指定
v2ops govern "--state=$external\v2-state.json" "--doctors-file=$external\doctors.txt"
```

`govern` 校验 state 的地址与热账户地址（state 若已记过不同的 hot 地址则拒绝），用 owner 调 `addSubmitter(新热账户地址)`（已为 true 则跳过）与 `registerDoctorKey(公钥)`（已登记则跳过），随后**读回链上状态**确认：`submitters(hot)==true`、清单里每个 `isDoctorKeyRegistered(key)==true`、四个历史泄露地址 `submitters(...)==false`，并把结果更新到 state（`hotAccountAddress`、`submitterAlreadyAllowed`、`addSubmitterTxHash`、`doctorKeysTotal`、`doctorKeysAlreadyRegistered`、`doctorKeysRegisteredNow`、`governanceAt`）。重跑时已登记项不会再发交易（`doctorKeysRegisteredNow:0`、无新的 tx 哈希）。刻意不提供任意地址白名单操作，也不支持删除/替换白名单地址；需要换热账户时重新 `deploy` 到新 state、新合约。`--doctors-file` 可以不带（只治理 submitter），但上线前应把有效医生公钥全部登记。

### 4.4 幂等登记 V2 为 PREPARING（不切换线上写路由）

数据库连接只从 env（或 `--jdbc-url/--db-user/--db-password` 覆盖）：`DB_URL`（如 `jdbc:mysql://127.0.0.1:3306/meditrust?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true`）、`DB_USERNAME`（默认 `root`）、`DB_PASSWORD`。

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/meditrust?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true'
$env:DB_USERNAME = '<db user>'
$env:DB_PASSWORD = '<db password>'
v2ops register "--state=$external\v2-state.json"
# => {"action":"INSERTED","id":2,"contractAddress":"0x...","role":"PREPARING",...,"activeWriteBefore":"0x<V1>","activeWriteAfter":"0x<V1>"}
```

`register` 在一个事务里 `SELECT ... FOR UPDATE`：无 V2 行 → 插入 `contract_version='V2'`、`role='PREPARING'`（`contract_name='MedicalEvidence'`、`code_hash`、`deploy_tx_hash`、`remark` 记 owner/hot）；已有**同地址** V2 行 → `action:UPDATED` 只刷新 `code_hash/deploy_tx_hash/remark/updated_at`，**绝不覆盖 role**（已经是 ACTIVE_WRITE 或回滚后的 READ_ONLY 都不会被这次调用改动）；已有**不同地址** V2 行 → 拒绝（不允许同一群组静默覆盖登记；报错给出已有 id 与地址，请人工核对：若确认沿用旧地址，用旧地址和原始部署 state 重试即可，登记按地址匹配且幂等；否则用从未登记过的新群组重新 deploy+govern+register；现有新 state 的地址不会被登记）。事务提交前读 `ACTIVE_WRITE`（`selectActiveWriteByGroup`）前后值，若被本次操作改变则回滚并报错；正常结果 `activeWriteBefore=activeWriteAfter=V1`。成功后 state 增加 `registryId/registryRole/registryAction/registeredAt`。

重复 `register` 是安全的：V1 仍是唯一 `ACTIVE_WRITE`，V2 仍是 `PREPARING`。

### 4.5 运行时环境变量与启动预检

后端运行时（`ruoyi-admin` 的 `application.yml`，见 `HRIP_Backend_match/ruoyi-admin/src/main/resources/application.yml` 的 `fisco:` 块）只认这些：

| 环境变量 | 说明 |
|---|---|
| `FISCO_NODES` | 节点列表，默认 `127.0.0.1:20200` |
| `FISCO_GROUP_ID` | 群组，默认 `1` |
| `FISCO_CERT_PATH` | **外部** SDK 证书目录（`ca.crt`/`sdk.crt`/`sdk.key`），默认 `secrets/fisco/conf`（相对 `HRIP_Backend_match` 工作目录） |
| `FISCO_EVIDENCE_ADDRESS` | 证据合约地址；**上线 V2 后到 #130 之前仍保持 V1 的 ACTIVE_WRITE 地址**；回滚时不变 |
| `FISCO_ACCOUNT_FILE_PATH` | 热账户 MEDITRUST 加密 PEM 路径；**无默认账号文件**（为空时后端走 SDK 自生成临时账号，仅用于无链/测试；生产必须显式配置） |
| `FISCO_ACCOUNT_PASSWORD` | 热账户 PEM 口令；**无默认/空口令**。若配置了 `FISCO_ACCOUNT_FILE_PATH` 但口令为空，网关会抛 `热账户 PEM 已配置但口令为空：请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供口令` |

**绝不能**把 `FISCO_OWNER_PRIVATE_KEY` 写进后端运行时 env（`ApplicationContext` 不读它，`run-backend.sh` 不传它；一键预检若发现它存在会告警）。owner 私钥只在离线运维机用于 `deploy/govern/revoke-doctor`。

`ApplicationContext` 不再把任何账号配置交给 FISCO SDK 的 `ConfigProperty`（SDK 初始化不加载明文 PEM、不会自动生成账号）；`FiscoBlockchainEvidenceGateway` 用 `HotAccountPem` 解密后把新 keypair 装进 client 的 `CryptoSuite`。配置了 PEM 但口令错/文件缺失/格式不对会快速失败，不会回退到其他账号。

桌面交付（`packaging/desktop/config/application-desktop.yml` + `scripts/run-backend.sh`）使用同样约定：`FISCO_ACCOUNT_FILE_PATH` 默认 `${PREFIX}/app/account/hot-account.pem`，启动脚本在文件缺失/口令为空/不是 MEDITRUST 加密 PEM 时直接报错退出，不再自动挑选 `*_key_*.pem`。

本地一键预检：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/oneclick-preflight.ps1 -RepoRoot .
```

预检检查 `FISCO_CERT_PATH` 下的 `ca.crt/sdk.crt/sdk.key`；要求 `FISCO_ACCOUNT_FILE_PATH` **显式配置**且文件存在并带 `-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----` armor（明文 PEM 报 `not a MEDITRUST encrypted PEM`）；要求 `FISCO_ACCOUNT_PASSWORD` 非空且不是 `CHANGE_ME`（不打印值）；非空 `FISCO_OWNER_PRIVATE_KEY` 存在则直接 `[FAIL]`（与 `run-backend.sh` 启动前硬拒绝一致：owner 只属于离线运维机，误写进运行时 env/密钥库时预检失败并提示移除；空值忽略）。模板文件（`local.env.bat.example`、`deploy/local-demo/local-demo.env.example.bat`、`deploy/online-demo/env/online-demo.env.example`）只留占位注释，不含任何真实账号/口令。

## 5. 吊销医生公钥（按需，owner）

`--pubkey-file` 必须**恰好包含一个**公钥（与当次登记时相同的 Base64 字符串，文件格式同 `doctors.txt`）。

```powershell
$env:FISCO_OWNER_PRIVATE_KEY = '<owner 私钥，仅离线机>'
$env:FISCO_ACCOUNT_PASSWORD = '<只在需要时；revoke 不读取热账户>'
v2ops revoke-doctor "--state=$external\v2-state.json" "--pubkey-file=$external\revoked-doctor.pub"
# => {"contractAddress":"0x...","revokedPubKeySha256":"<公钥 sha256 前 24 hex>","revokeTxHash":"0x...","alreadyRevoked":false,"isDoctorKeyRegistered":false}
```

`revoke-doctor` 用 owner 调 `revokeDoctorKey(pubkey)` 并发起交易，等回执成功后再读 `isDoctorKeyRegistered(pubkey)` 确认是 `false`（若本来就没登记：`alreadyRevoked:true`、`revokeTxHash:null`，幂等）；state 记录 `revokedPubKeySha256`（SHA-256(公钥 UTF-8) 前 12 字节的 hex，用于审计关联，不回显完整公钥）与 `revokeTxHash/revokedAt`。

链上效果（`MedicalEvidenceV2.sol`）：`storeEvidence` 第 131 行要求 `doctorKeyStatus[keccak256(bytes(signerPubKey))]` 为 true；`revokeDoctorKey` 把该映射位清零后，该医生签名的**新**证据交易会 revert（`signerPubKey not registered`）；已经被收录的历史证据的 `contentHash/doctorSignature/signerPubKey` 仍在原版本上，不依赖当前白名单、不会被删除，新提交的其他已登记医生仍正常。已上链历史证据的严格验真不访问医生公钥登记表，因此吊销后历史证据仍应 `TRUSTED`（前提是原记录/版本/回执未变；真实 drill 已验证）。

## 6. 回滚：只切登记表角色，保留 V1 配置

```powershell
$env:DB_URL = '<同 register>'
$env:DB_USERNAME = '<db user>'
$env:DB_PASSWORD = '<db password>'
v2ops rollback "--v1-address=0x<V1 的 ACTIVE_WRITE 地址>"   # 可选 --group=1（或 env FISCO_GROUP_ID，默认 1）
# => {"v1Id":1,"demotedRows":1,"activeWrite":"0x<V1>","message":"已回滚：V2 记录保留为 READ_ONLY，V1 恢复 ACTIVE_WRITE；FISCO_EVIDENCE_ADDRESS 等 V1 配置保持不变"}
```

`rollback` 在一个事务里：把该群组所有 `contract_version='V2'` 且 role 不是 `READ_ONLY` 的行置为 `READ_ONLY`（`demotedRows` 为受影响 V2 行数），把 `--v1-address` 对应的 V1 行置回 `ACTIVE_WRITE`，再读 `selectActiveWriteByGroup` 必须等于 V1 地址后提交。**不删除任何注册表行、不改 `FISCO_EVIDENCE_ADDRESS` 或任何 V1 配置，也不改任何链上状态**；V2 已写的历史证据仍按其锚定地址可查可验（严格验真按 evidence 记录里的 `anchor_contract_address` 选合约）。回滚后若想再次以 V2 为 ACTIVE_WRITE，属于 #130 之后的切流操作，不在本 CLI 范围；本 CLI 的 `register` 重跑只会刷新 V2 元数据且保持 `READ_ONLY`。

## 7. 测试链演练（#129 验收证据）

自动化演练测试：`HRIP_Backend_match/ruoyi-system/src/test/java/com/ruoyi/system/ops/Issue129V2GovernanceDrillTest.java`（默认跳过；`-Dmeditrust.v2.chain.test=true` 开启，需要本地 FISCO 2.x 测试链在 `127.0.0.1:20200`/`-Dfisco.test.peers` 上可达）。演练用 JUnit 驱动真实链：`generate-hot-account` 走运维 CLI；`govern` 直接调用 `V2GovernanceOps.applyGovernance`（同一实现，第二遍验证幂等）；吊销先用 `MedicalEvidenceV2.revokeDoctorKey` 真实发交易再验证新证据被拒与历史仍 TRUSTED，最后以 `V2GovernanceOps.revokeDoctorKey` 验证已吊销幂等。运维 CLI 的 `deploy/govern/register/rollback/revoke-doctor` 子命令另有 JUnit 逻辑与参数校验测试（`V2GovernanceCliTest`、`V2GovernanceOpsTest`、`V2RegistryRegistrarTest`，H2/本地）；真实 MySQL 的登记/回滚及真实线上切流由 #130 上线步骤负责验证。

```powershell
# 在 HRIP_Backend_match/ 下，测试前确认测试链已启动（127.0.0.1:20200）
$env:FISCO_CERT_PATH = 'secrets\fisco\conf'
D:\tools\apache-maven-3.9.16\bin\mvn.cmd -o -pl ruoyi-system test `
  '-Dtest=Issue129V2GovernanceDrillTest,V2GovernanceCliTest,V2GovernanceOpsTest' `
  '-Dmeditrust.v2.chain.test=true'
```

演练每次运行都用内存临时 owner/热账户/医生 key 在测试链上重新部署一份全新 V2 并做完整闭环，过程与结果写入 `ruoyi-system/target/issue129-v2-governance-drill-record.json`（**一次性临时密钥永不落盘/不写 state；该记录不含任何私钥或口令**）。最近一次通过的摘要（2026-12-28 17:31–17:32，测试链群组 1，`finishedAt=2026-12-28T17:32:04.044153300+08:00`）：

| 证据 | 值 |
|---|---|
| V2 合约地址 | `0x8200fbc0ad4ff307e447584a38df81b011c32283` |
| 部署交易（区块 `0x103`） | `0xab6d410240151e48e68456ccf64f7807feb6b118278cddbb663f942847f70016` |
| 运行时字节码 keccak `codeHash`（13496 字节，每次相同） | `0x8bb73fd70529ebf593da9a48a583b9eada7c0d8a46035d40b5da16e249a46540` |
| owner 地址（临时） | `0xed4fbfb61d60501205c007c253e9476fafe1e947` |
| 新热账户地址（临时） | `0x6ec1e2aaf1c46b9dda76d7cddbfe541b87cf518c` |
| `addSubmitter(新热账户)` 交易 | `0xc8127fd7d257cbafef981943cd826adb3ca99b966c845d6db3c15f9434969f95` |
| 医生公钥登记（2 把）交易 | `0xabb4fd2bb165a69cc3a79f3729a815927dcc4ce60d354e86e7f993dc83d40607`、`0xcd66a9ca465c178749eaea7ab2cc29837f8f7ddd69103e86aa21ca16900223a1` |
| 新热账户经网关写 V2 的 `storeEvidence` 交易（区块 `0x107`） | `0x895f4523dd79e8ce0fa32a2cc1a401e613a04dc53696145525b23b5eba684386`（同一调用重放：`0xe0cf5175f797eb0ed42089bdefb01a5a9b4aae84da7f30f6ce7035ff080d217f`） |
| 写入后严格验真 | `verificationStatus=TRUSTED`，`hashMatch/signatureValid/chainReceipt/pubKeyChainMatch/txReceiptVerified` 全 `true`，`reasonCodes=[]` |
| `revokeDoctorKey(医生 A 公钥)` 交易（区块 `0x109`） | `0x1ec4654740d35cfa2db007c759d501d2017711f4d45762538faa291f675726f3` |
| 吊销后医生 A 再写新证据的交易（真实回执） | `0x9001943a0b7120be8fb3ad69455042600e87125e1d1d2d0fa5c4281268f509ae`，回执 `status=0x16`（revert：`signerPubKey not registered`），测试断言被拒绝 |
| 吊销后历史证据严格验真（重新起网关读取） | 仍 `TRUSTED`（`hashMatch/signatureValid/chainReceipt/pubKeyChainMatch/txReceiptVerified` 全 `true`，`reasonCodes=[]`） |
| 幂等重跑 | `govern` 二次执行无新交易；`register`：首次 `{action:INSERTED,id:2,role:PREPARING,activeWriteBefore/After:0xfd1dc8...}`，重跑 `{action:UPDATED,role:PREPARING}`，V1 始终是 `ACTIVE_WRITE` |
| 回滚演练（H2 内存 MySQL 模式，不触真实 MySQL） | `{v1Id:1,demotedRows:1,activeWrite:V1}`；V2 行保留为 `READ_ONLY` |

> 说明：演练的注册表断言跑在 H2 内存库（MySQL 模式 DDL，仅用于验证 SQL/事务语义），**未触碰真实 MySQL 的登记表**；真实链的合约部署/治理/证据交易是真实的本地测试链交易。记录文件会注明 H2 的 `activeWrite(0xfd1dc8...)` 是种子值。

## 8. 排障

| 现象 | 原因与处理 |
|---|---|
| `[v2-ops] ERROR: IllegalStateException: 请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供热账户 PEM 口令` | 未设置 env 口令（或为空）；`generate-hot-account`/`govern`/`hot-address` 必需。口令不从命令行传。 |
| `不是受支持的 MediTrust 加密 PEM（缺少 BEGIN/END 标识）；拒绝加载明文私钥` | 把明文 SDK PKCS#8 PEM 或旧 `0Admin_key_*.pem` 传给了后端/CLI；用 `generate-hot-account` 生成新热账户，线上换新 PEM。 |
| `热账户 PEM 已配置但口令为空` | 后端设置了 `FISCO_ACCOUNT_FILE_PATH` 但没设 `FISCO_ACCOUNT_PASSWORD`；补 env（桌面脚本与预检也会直接拦截）。 |
| 热账户 PEM 解密失败 / `AEADBadTagException` 类错误 | 口令不对或文件被改动；先 `hot-address --pem=...` 验证。口令丢失不能恢复，直接生成新热账户并重新 `deploy`+`govern` 到新合约（不要覆盖旧 state）。 |
| PKIX `Path does not chain with any of the trust anchors` / `certificate verify failed` | `FISCO_CERT_PATH` 指向的 SDK 证书与当前节点不匹配，或证书被误打进 jar；换回该链对应的外部证书目录。 |
| `热账户 PEM 地址 ... 与状态文件记录的 ... 不一致；拒绝治理` | `--hot-pem`/env 与 state 里已登记的热地址不同；确认是否想换账户（换则新建 state 重新 deploy），不要强行改 state。 |
| `合约登记表已存在地址不同的 V2 记录（id=..., address=...）；拒绝重复部署覆盖` | 数据库已有另一份 V2 部署；请人工核对该行：不要覆盖已生效的 V2 记录。若确认沿用旧地址，用旧地址与原始部署 state 重试（登记按地址匹配、幂等）；否则换未登记过的新群组重新 deploy+govern+register。 |
| `登记 V2 时检测到 ACTIVE_WRITE 被改变` | 并发切换了写角色；事务已回滚。重查 `medical_contract_registry` 的 `ACTIVE_WRITE` 后重试。 |
| `storeEvidence` revert `signerPubKey not registered`（status `0x16` 等非 0） | 对应医生公钥未登记或已被吊销；重新走 `govern --doctors-file` 登记（若确需恢复）或由其他已登记医生签名。 |
| 运行时 env 出现 `FISCO_OWNER_PRIVATE_KEY` | 一键预检报 `[FAIL]`，`run-backend.sh` 启动前硬拒绝并退出（不打印值）；从后端运行时 env/密钥库移除，owner 私钥只属于离线运维机。 |

## 9. 范围之外 / 后续

- **#130**：registry 驱动的 V1/V2 写路由与切流（`ACTIVE_WRITE` 真正被后端采用），以及回滚后的读路径一致性。本票只保证：V2 登记为 `PREPARING` 时线上 `ACTIVE_WRITE` 仍是 V1，且新证据可以由新热账户直接写入 V2 并按严格验真 `TRUSTED`。
- 轮换热账户、多群组：按新群组/新地址分别 deploy/govern/register；旧群组的 V1 配置不动。
- 现有 `deploy/online-demo/chain/deploy-evidence-contract.sh` 是 V1 演示脚本，不用于本流程；V2 一律用本手册的运维 CLI。
