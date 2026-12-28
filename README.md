<div align="center">

# 云链·医问 · Ruoyi-MediTrust

**真正可验真的电子病历——签署、联盟链存证、可证明未被篡改。**

[English](README.en.md) · [简体中文](README.md) · [日本語](README.ja.md)

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/zhengcookie/Ruoyi-MediTrust/ci.yml?branch=main&style=for-the-badge&label=CI" alt="CI" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/stargazers"><img src="https://img.shields.io/github/stars/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Stars" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/network/members"><img src="https://img.shields.io/github/forks/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Forks" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://img.shields.io/github/contributors/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Contributors" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues"><img src="https://img.shields.io/github/issues/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Issues" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="License: MIT" /></a>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust"><img src="docs/assets/hero-en.svg" alt="Ruoyi-MediTrust 项目横幅" width="100%" /></a>

<p align="center">
  <b>基于</b> RuoYi · Vue 3 · Spring Boot · FISCO-BCOS 2.x · Solidity
</p>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=enhancement">✨ 提出新功能</a> · <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=bug">🐛 报告 Bug</a> · <a href="#快速开始">🚀 快速开始</a>

</div>

---

## 为什么做这个项目

> 电子病历的可信度，取决于它背后的证据。本项目把链路闭合：**创建 → 签署 → 上链存证 → 验真**，让每一份病历都能对照一条连平台运营方都无法悄悄改写的链来核验。

- **链上最小数据**：链上只保存 `SHA-256` 内容哈希、签名、公钥与元数据，病历正文留在业务库。见 [ADR-0003](docs/adr/0003-chain-minimal-data.md)。
- **三重验真**：`hashMatch ∧ signatureValid ∧ chainReceipt` 三者同时成立才算通过，仅篡改本地数据库无法通过。
- **一版本一存证**：每个病历版本按固定字段顺序规范化后哈希、签署、上链，历史版本可追溯。
- **角色隔离**：医生创建/签署/上链，患者查看/验真；访问策略禁止管理员读取病历正文。
- **本地可复现**：一键启动脚本带 fail-fast 预检，启动前先检查端口、密钥、证书与构建产物。

<sub>术语与信任边界：[GLOSSARY.md](GLOSSARY.md) · [医疗身份基线](docs/medical-identity-baseline.md)</sub>

---

## 界面预览

<p align="center"><sub>截图来自 <code>ruoyi-web-vue3-ts/e2e/</code> 的 Playwright 存证链路回归。</sub></p>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/03-doctor-evidenced.png" alt="医生端病历管理" width="100%" />
      <br /><sub><b>医生端 · 病历管理</b><br />创建 → 签署 → 上链，逐版本显示状态</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/04-doctor-verify-dialog.png" alt="验真弹窗" width="100%" />
      <br /><sub><b>验真结果弹窗</b><br />哈希一致 + 签名有效 + 链上回执</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/05-patient-my-medical.png" alt="患者端我的病历" width="100%" />
      <br /><sub><b>患者端 · 我的病历</b><br />查看病历并核验存证</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/06-patient-verify-dialog.png" alt="患者端验真" width="100%" />
      <br /><sub><b>患者端 · 验真</b><br />同一套信任检查，患者侧视角</sub>
    </td>
  </tr>
</table>

---

## 验真是怎么走的

```
  医生                      应用                           FISCO-BCOS 链
    |                            |                                 |
    |-- 创建病历 -------------->|                                 |
    |                            |-- 规范化（固定字段顺序）         |
    |                            |-- SHA-256 -> contentHash        |
    |<-- ECDSA 签署 -------------|                                 |
    |-- /evidenceMedicalRecord ->|-- storeEvidence(tx) ----------->|
    |                            |-- 校验 receipt.status ----------|
    |                            |<-- tx hash / 区块 / 合约地址 -----|
    |                            |                                 |
    |-- GET /verifyMedicalRecord |                                 |
    |                            |-- 重算哈希 -------------------->|
    |                            |-- 验签（版本固化公钥快照）       |
    |                            |-- queryEvidence --------------->|
    |                            |<-- trusted = 三者同时成立 -------|
```

**状态流转**：`PENDING` → `EVIDENCED`（成功）或 `FAILED`（需人工重投）。

**精确保证**（值得细读，因为很容易把话说满）：

- 验签用的是该版本签署时固化在版本记录里的公钥快照（`signer_pub_key`）：医生换钥后旧版本仍用旧快照验签；快照为空（未固化）的版本如实判为未固化、验签不通过，**不会回退到医生档案里的最新公钥**，也不会用存证记录里的公钥兜底。验真/补登时链上返回的 `signerPubKey` 若与版本固化快照不一致，同样不认。
- 只有当链上返回的 `doctorSignature` **非空**时才比对「链上签名 == 本地签名」；而 `storeEvidence` 合约不校验签名非空，因此哈希一致但链上签名为空时，`trusted` 仍可能为 `true`。
- 字段级加密（`ENC:v1`）覆盖病历三段文本与版本快照；存量明文行在执行 opt-in 迁移前仍是明文。

---

## 功能矩阵

| 模块 | 亮点 |
| --- | --- |
| **医生端** | 首页统计、预约审批、患者管理、病历创建/签署/上链/验真 |
| **患者端** | 挂号预约、我的病历、独立验真 |
| **区块链层** | `MedicalEvidence` / `MedicalPlatform` Solidity 合约，SDK 2.9.1，单群组 2.x 节点 |
| **信任控制** | RBAC、访问策略（管理员不可读病历正文）、授权与审计日志、字段加密 |
| **工程化** | Maven 多模块后端、Vue 3 + TypeScript 前端、CI 门禁、Playwright 存证 E2E |

---

## 技术栈

<div align="center">
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue_3.5-35495E?style=for-the-badge&logo=vuedotjs&logoColor=4FC08D" alt="Vue 3.5" /></a>
  <a href="https://www.typescriptlang.org/"><img src="https://img.shields.io/badge/TypeScript_5.9-3178C6?style=for-the-badge&logo=typescript&logoColor=white" alt="TypeScript 5.9" /></a>
  <a href="https://vite.dev/"><img src="https://img.shields.io/badge/Vite_8-646CFF?style=for-the-badge&logo=vite&logoColor=white" alt="Vite 8" /></a>
  <a href="https://element-plus.org/"><img src="https://img.shields.io/badge/Element_Plus-409EFF?style=for-the-badge" alt="Element Plus" /></a>
  <a href="https://pinia.vuejs.org/"><img src="https://img.shields.io/badge/Pinia-FFD859?style=for-the-badge&logo=pinia&logoColor=black" alt="Pinia" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring_Boot_2.5.15-6DB33F?style=for-the-badge&logo=springboot&logoColor=white" alt="Spring Boot 2.5.15" /></a>
  <a href="https://fisco-bcos-documentation.readthedocs.io/"><img src="https://img.shields.io/badge/FISCO--BCOS_2.x-1A9CFF?style=for-the-badge" alt="FISCO-BCOS 2.x" /></a>
  <a href="https://soliditylang.org/"><img src="https://img.shields.io/badge/Solidity-363636?style=for-the-badge&logo=solidity&logoColor=white" alt="Solidity" /></a>
  <a href="https://www.mysql.com/"><img src="https://img.shields.io/badge/MySQL_8.0-4479A1?style=for-the-badge&logo=mysql&logoColor=white" alt="MySQL 8.0" /></a>
  <a href="https://redis.io/"><img src="https://img.shields.io/badge/Redis-DC382D?style=for-the-badge&logo=redis&logoColor=white" alt="Redis" /></a>
</div>

| 层 | 技术 |
| --- | --- |
| 前端 | Vue 3.5 + TypeScript 5.9 + Element Plus + Vite 8 + Pinia |
| 后端 | Spring Boot 2.5.15（RuoYi 3.8.7，Maven 多模块，Java 8 编译目标） |
| 区块链 | FISCO-BCOS Java SDK 2.9.1 + Solidity 合约（`MedicalEvidence`、`MedicalPlatform`） |
| 存储 | MySQL 8.0（库名 `meditrust`）+ Redis |

---

## 快速开始

### 环境要求

- JDK 11（启动脚本优先用 `JAVA_HOME\bin\java.exe`，否则用 PATH 上的 `java.exe`；Maven 编译目标为 Java 8）
- Maven 3.x（仓库未附带 wrapper）
- Node.js `^20.19.0 || >=22.12.0`（Vite 8 的要求）
- MySQL 8.0、Redis（默认 `127.0.0.1:6379`）
- FISCO-BCOS 2.x 节点，默认 `127.0.0.1:20200`、群组 `1`（开发链；一键启动预检对节点不可达只告警，后端仍可启动，但真实上链存证不可用）
  - 根目录 `local.env.bat` 只服务开发/本地联调：默认连 20200、群组 1；用 `FISCO_NODES`、`FISCO_GROUP_ID`（正整数，默认 `1`）覆盖，用 `FISCO_CERT_PATH` 指向与节点匹配的**包外** SDK 证书目录（`ca.crt`/`sdk.crt`/`sdk.key`，相对路径从 `HRIP_Backend_match` 工作目录解析，默认 `secrets/fisco/conf`），并设置部署在 20200 的 `FISCO_EVIDENCE_ADDRESS`。后端热账户必须是 `FISCO_ACCOUNT_FILE_PATH` 显式指向的 **MEDITRUST 加密 PEM**（`-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----`，由 V2 运维 CLI 生成的新热账户），口令由 `FISCO_ACCOUNT_PASSWORD` 环境变量提供；没有默认账号文件，没有默认/空口令，明文 PKCS#8 PEM 会被拒绝，`owner` 私钥只在离线运维机、绝不进入后端运行时。步骤见 [`docs/v2-governance-runbook.md`](docs/v2-governance-runbook.md)。换链/重建节点后必须同步换证书与热账户，否则会报 PKIX `Path does not chain with any of the trust anchors` / `certificate verify failed`。
  - 仓库历史曾跟踪旧 `conf`/`account` 材料；它们不应再被视为机密或可信凭据。旧地址（例如 `0xb4f940e971b07ba2182176b6b068ad8aeb59aa42`）永不进入 V2 白名单，也不能再作为热账户。拿到仓库后请使用自行生成/签发的证书与轮换后的新热账户；证书、加密 PEM 与口令只放外部本地目录（`HRIP_Backend_match/secrets/` 等已在 `.gitignore` 中），绝不放进 `src/main/resources` 或打进 jar。一键预检会要求显式配置的加密 PEM 存在且带正确 armor，并要求非空 `FISCO_ACCOUNT_PASSWORD`，但不会复制材料到打包资源。
  - 20210 演示链只给 `deploy/online-demo` 用，不写进根目录 `local.env.bat`；演示用自己的 env（参考 `deploy/online-demo/env/online-demo.env.example`）并覆盖 `FISCO_NODES`/`FISCO_CERT_PATH`/`FISCO_ACCOUNT_FILE_PATH`/`FISCO_ACCOUNT_PASSWORD`/`FISCO_EVIDENCE_ADDRESS`（按需 `FISCO_GROUP_ID`）。V2 部署与治理步骤同样见 [`docs/v2-governance-runbook.md`](docs/v2-governance-runbook.md)；上线时 `FISCO_EVIDENCE_ADDRESS` 仍指向 ACTIVE_WRITE 的 V1，V2 先登记为 PREPARING。

### 1. 克隆与配置

```sh
git clone https://github.com/zhengcookie/Ruoyi-MediTrust.git
cd Ruoyi-MediTrust
```

Windows 环境下，复制配置模板并填入真实值：

```bat
copy local.env.bat.example local.env.bat
```

预检至少需要以下变量：

| 变量 | 用途 |
| --- | --- |
| `MEDITRUST_SIGN_MASTER_KEY` | 医生签名私钥加密托管的主密钥 |
| `MEDITRUST_RECORD_KEY` | 病历内容字段加密（`ENC:v1`）的主密钥 |
| `FISCO_EVIDENCE_ADDRESS` | 已部署的存证合约地址（`0x` 开头 40 位 hex） |

非本地演示（`MEDITRUST_LOCAL_DEMO != true`）时还必须提供 `MAIL_USERNAME` / `MAIL_PASSWORD`，且 `MEDITRUST_EXPOSE_VERIFICATION_CODE` 不能为 `true`。离线演示可复制 `deploy/local-demo/local-demo.env.example.bat`（模板里的 `CHANGE_ME` 占位值会被预检拒绝）。详见 [密钥与配置安全管理](docs/fixes/secrets-management.md)。

### 2. 准备数据库

- 已有 `meditrust` 库：按顺序执行 `HRIP_Backend_match/sql/` 下的 `upgrade_t*.sql`（幂等）；其中 T3 依赖 T2，T5 依赖 T2/T3，T10 依赖 T1/T2，执行前先看 [医疗身份基线](docs/medical-identity-baseline.md) 的检查清单。
- 全新环境：仓库目前**没有**可直接从零建库的完整基线脚本。请向维护者索取当前库备份（`meditrust_backup_*.sql`，已被 gitignore）。`meditrust-chain.sql` 是历史导出，不要用它初始化数据库。

### 3. 手动构建与启动

```powershell
cd HRIP_Backend_match
mvn -DskipTests package
java -jar ruoyi-admin\target\ruoyi-admin.jar     # http://localhost:8085

cd ..\ruoyi-web-vue3-ts
npm install
npm run dev                                       # http://localhost:5173
```

启动后端前先在 cmd 会话里加载环境变量（`call ..\local.env.bat`）。开发服务器把 `/dev-api` 代理到 `http://localhost:8085`。

### 4. 一键启动（Windows）

先构建产物，再运行仓库根目录的 `一键启动.bat`：

```bat
cd HRIP_Backend_match && mvn -pl ruoyi-admin -am package -DskipTests
cd ..\ruoyi-web-vue3-ts && npm ci --legacy-peer-deps && npm run build:prod
```

启动脚本会执行 `scripts/oneclick-preflight.ps1`，任何必需变量、密钥、证书、端口或构建产物缺失都会 fail-fast；FISCO 节点不可达只告警，后端仍会启动。启动后端后脚本会轮询 `/captchaImage` 等待 8085 就绪（最长约 90 秒），再拉起前端 `5173`（`vite preview`，`/prod-api` → `8085`），避免后端预热期间前端代理返回 502。预检只判断依赖可达与文件存在，不校验数据库口令或合约有效性；`MediTrustStartupSelfCheck` 负责启动时的配置校验。

---

## 测试与检查

| 位置 | 命令 |
| --- | --- |
| 后端 | `mvn test`（在 `HRIP_Backend_match/` 下） |
| 前端类型检查 | `npm run type-check` |
| 前端单元测试 | `npm test` |
| 前端 Lint | `npm run lint:check` |
| 存证 E2E | [e2e/README.md](ruoyi-web-vue3-ts/e2e/README.md)（需前后端与链全部在跑） |

---

## 路线图

- [x] 存证闭环：创建 → 签署 → 上链 → 验真
- [x] 医生端 / 患者端界面与 Playwright 存证链路回归
- [x] CI 门禁：后端单测、前端 lint / type-check / 单测 / 生产构建
- [ ] AI 病历助手：仅处理授权数据，不写诊断结论、不绕过权限、不直连链私钥

计划与优先级见 [项目升级实施方案](docs/upgrade/项目升级实施方案.md)，已知问题见 [open issues](https://github.com/zhengcookie/Ruoyi-MediTrust/issues)。

---

## 参与贡献

欢迎提交 Issue 和 Pull Request，任何贡献都很有价值。

1. Fork 本仓库并建分支：`git checkout -b feature/AmazingFeature`
2. 提交：`git commit -m 'Add some AmazingFeature'`
3. 推送：`git push origin feature/AmazingFeature`
4. 打开 Pull Request

提交前先在本地跑通「测试与检查」里的命令；CI 会在每个 PR 上执行后端单测与前端 lint / type-check / 单测 / 生产构建。

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://contrib.rocks/image?repo=zhengcookie/Ruoyi-MediTrust" alt="Contributors" /></a>

---

## 许可证

MIT © 2025–2026 zhengcookie — 见 [LICENSE](LICENSE)。
前端目录 `ruoyi-web-vue3-ts/` 保留了上游 RuoYi-Vue3 的 MIT 许可证（Copyright (c) 2023 黄龙）。

---

## 联系与致谢

[GitHub @zhengcookie](https://github.com/zhengcookie) · [项目地址](https://github.com/zhengcookie/Ruoyi-MediTrust)

感谢 [RuoYi](https://www.ruoyi.vip)、[FISCO-BCOS](https://github.com/FISCO-BCOS/FISCO-BCOS) 与 [FISCO-BCOS Java SDK](https://github.com/FISCO-BCOS/java-sdk)。
