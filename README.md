# 云链·医问（Ruoyi-MediTrust）

基于 [RuoYi](https://www.ruoyi.vip) 深度开发的医疗健康管理系统，使用 FISCO-BCOS 联盟链对电子病历做存证与验真。

## 功能概览

- **医生端**：首页统计、个人信息、挂号预约审批、患者管理、电子病历管理（创建病历 → 签署 → 上链存证 → 验真）。
- **患者端**：挂号预约、我的病历（查看、验真）。
- **公共端**：注册、登录、健康大屏，以及 RuoYi 自带的系统管理能力。

## 存证与验真

- 每个病历版本按固定字段顺序规范化后计算 SHA-256（`contentHash`），医生签署后写入链上存证合约；链上只保存哈希、签名、公钥与元数据，**病历正文不上链**。
- 验真要求三项同时成立：重算哈希与链上一致、签名有效、链上有该证据。
- 存证状态：`PENDING`（已落库待上链）→ `EVIDENCED`（交易成功）或 `FAILED`（失败需人工重投）。
- 术语与边界见 [GLOSSARY.md](GLOSSARY.md)、[ADR-0003](docs/adr/0003-chain-minimal-data.md)。

## 技术栈

| 层 | 技术 |
| --- | --- |
| 前端 | Vue 3.5 + TypeScript + Element Plus + Vite 8 + Pinia |
| 后端 | Spring Boot 2.5.15（RuoYi 3.8.7，Maven 多模块，Java 8 编译目标） |
| 区块链 | FISCO-BCOS Java SDK 2.9.1 + Solidity 合约（`MedicalEvidence`、`MedicalPlatform`） |
| 存储 | MySQL 8.0（库名 `meditrust`）+ Redis |

## 目录结构

```text
HRIP_Backend_match/   后端 Maven 多模块，ruoyi-admin 为启动模块
  └─ sql/             建库、初始化与增量升级脚本
ruoyi-web-vue3-ts/    前端 Vue 3 + TypeScript
  └─ e2e/             Playwright 存证链路回归
docs/                 技术方案、ADR、调研与修复记录
GLOSSARY.md           领域术语表
一键启动.bat          本机一键启动脚本
```

## 快速开始

### 环境要求

- JDK 11（`一键启动.bat` 固定使用 `jdk-11.0.2`；Maven 编译目标为 Java 8）
- Maven 3.x（仓库未附带 wrapper）
- Node.js `^20.19.0 || >=22.12.0`（Vite 8 的要求）
- MySQL 8.0、Redis（默认 `127.0.0.1:6379`）
- FISCO-BCOS 2.x 节点，默认 `127.0.0.1:20200`、群组 `1`

### 1. 配置环境变量

复制模板并填写真实值（`local.env.bat` 已在 `.gitignore` 中，请勿提交）：

```bat
copy local.env.bat.example local.env.bat
```

模板包含 `DB_PASSWORD`、`DRUID_PASSWORD`、`JWT_SECRET`、`MAIL_*`。链相关功能还需在环境中提供：

| 变量 | 用途 |
| --- | --- |
| `MEDITRUST_SIGN_MASTER_KEY` | 医生签名私钥加密托管的主密钥 |
| `FISCO_EVIDENCE_ADDRESS` | 已部署的存证合约地址 |

详见 [密钥与配置安全管理](docs/fixes/secrets-management.md)。

### 2. 准备数据库

- 已有的 `meditrust` 库：在 `HRIP_Backend_match/sql/` 下按序号执行 `upgrade_t*.sql` 增量升级脚本（幂等，可重复执行）；其中 T3 依赖 T2，T5 依赖 T2/T3，T10 依赖 T1/T2 且执行前需先看 [医疗身份基线](docs/medical-identity-baseline.md) 的检查清单。
- 全新环境：仓库目前**没有**可直接从零建库的完整基线脚本。`ry_20231130.sql` 与 `quartz.sql` 只建 RuoYi 基础表，`upgrade_t*.sql` 又假设 `info`、`appointments`、`medical_record` 等业务表已存在，因此需要向维护者索取一份当前库的基线备份（如 `meditrust_backup_*.sql`，已被 `.gitignore` 忽略，不在版本库中）。

> `meditrust-chain.sql` 已标注为非权威脚本（历史导出），不要用它初始化或覆盖数据库。

### 3. 构建并启动后端

```powershell
cd HRIP_Backend_match
mvn -DskipTests package
java -jar ruoyi-admin\target\ruoyi-admin.jar
```

后端监听 `http://localhost:8085`。启动前需加载上一步的环境变量：在 cmd 中先执行 `call ..\local.env.bat`，再运行上面的 `java -jar` 命令。

### 4. 启动前端

```powershell
cd ruoyi-web-vue3-ts
npm install
npm run dev
```

打开 `http://localhost:5173`。开发服务器把 `/dev-api` 代理到 `http://localhost:8085`。

### 一键启动

配置好 MySQL、Redis、FISCO 节点后，可直接运行根目录的 `一键启动.bat`：它会检查 3306 / 6379 / 20200 端口、拉起缺失的服务并启动前后端。

> 脚本中的工程路径、JDK 路径和 WSL 节点路径是作者本机配置，换机器时需要修改脚本顶部的变量。

## 测试与检查

| 位置 | 命令 |
| --- | --- |
| 后端 | `mvn test`（在 `HRIP_Backend_match/` 下） |
| 前端类型检查 | `npm run type-check` |
| 前端单元测试 | `npm test` |
| 前端 Lint | `npm run lint:check` |
| 存证链路 E2E | 见 [e2e/README.md](ruoyi-web-vue3-ts/e2e/README.md)（Playwright，需要前后端与链全部在跑） |

## 界面展示

以下截图来自 `ruoyi-web-vue3-ts/e2e/screenshots/` 的存证链路回归：

**医生端 · 病历管理（已上链存证）**

![医生端病历管理](ruoyi-web-vue3-ts/e2e/screenshots/03-doctor-evidenced.png)

**验真结果弹窗（哈希一致、签名有效、链上回执）**

![病历验真弹窗](ruoyi-web-vue3-ts/e2e/screenshots/04-doctor-verify-dialog.png)

**患者端 · 我的病历**

![患者端我的病历](ruoyi-web-vue3-ts/e2e/screenshots/05-patient-my-medical.png)

## 更多文档

- [架构决策记录](docs/adr/)
- [领域术语表](GLOSSARY.md)
- [医疗身份基线](docs/medical-identity-baseline.md)
- [FISCO-BCOS 文档导航](<FISCO-BCOS 文档导航.md>)

## 维护者

- [zhengcookie](https://github.com/zhengcookie)

## 致谢

- [RuoYi](https://www.ruoyi.vip) 提供基础框架
- FISCO-BCOS 开源社区提供区块链技术支持
