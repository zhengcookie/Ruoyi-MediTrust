<!-- 返回顶部锚点：参考 https://github.com/othneildrew/Best-README-Template/pull/73 -->
<a id="readme-top"></a>

<!-- 项目徽章 -->
<div align="center">
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/zhengcookie/Ruoyi-MediTrust/ci.yml?branch=main&amp;style=for-the-badge&amp;label=CI" alt="CI" /></a>
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://img.shields.io/github/contributors/zhengcookie/Ruoyi-MediTrust.svg?style=for-the-badge" alt="Contributors" /></a>
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/network/members"><img src="https://img.shields.io/github/forks/zhengcookie/Ruoyi-MediTrust.svg?style=for-the-badge" alt="Forks" /></a>
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/stargazers"><img src="https://img.shields.io/github/stars/zhengcookie/Ruoyi-MediTrust.svg?style=for-the-badge" alt="Stargazers" /></a>
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues"><img src="https://img.shields.io/github/issues/zhengcookie/Ruoyi-MediTrust.svg?style=for-the-badge" alt="Issues" /></a>
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="License" /></a>
</div>

<!-- 项目 LOGO -->
<br />
<div align="center">
  <a href="https://github.com/zhengcookie/Ruoyi-MediTrust">
    <img src="ruoyi-web-vue3-ts/src/assets/logo/logo.png" alt="Logo" width="80" height="80">
  </a>

  <h3 align="center">云链·医问（Ruoyi-MediTrust）</h3>

  <p align="center">
    基于 RuoYi 的医疗健康管理系统：电子病历签署上链、可验证、可追溯
    <br />
    <br />
    <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=bug">报告 Bug</a>
    &middot;
    <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=enhancement">提出新功能</a>
  </p>
</div>

<!-- 目录 -->
<details>
  <summary>目录</summary>
  <ol>
    <li>
      <a href="#关于项目">关于项目</a>
      <ul>
        <li><a href="#技术栈">技术栈</a></li>
        <li><a href="#目录结构">目录结构</a></li>
      </ul>
    </li>
    <li>
      <a href="#快速开始">快速开始</a>
      <ul>
        <li><a href="#环境要求">环境要求</a></li>
        <li><a href="#安装步骤">安装步骤</a></li>
      </ul>
    </li>
    <li>
      <a href="#使用指南">使用指南</a>
      <ul>
        <li><a href="#界面展示">界面展示</a></li>
        <li><a href="#一键启动">一键启动</a></li>
        <li><a href="#测试与检查">测试与检查</a></li>
      </ul>
    </li>
    <li><a href="#路线图">路线图</a></li>
    <li><a href="#参与贡献">参与贡献</a></li>
    <li><a href="#许可证">许可证</a></li>
    <li><a href="#联系">联系</a></li>
    <li><a href="#致谢">致谢</a></li>
  </ol>
</details>

<!-- 关于项目 -->
## 关于项目

云链·医问是基于 [RuoYi](https://www.ruoyi.vip) 深度开发的医疗健康管理系统。医生在医生端完成病历创建、签署与上链存证，患者可在患者端查看并验真——我们想解决的是「电子病历写完之后，怎么证明它没被改过、是谁签的」。

为什么这样做：
* **病历正文不上链**：链上只保存哈希、签名、公钥与元数据，原文留在业务库，减少链上敏感数据暴露。
* **三重验真**：重算哈希与链上一致、签名有效、链上确有该证据，三项同时成立才算验真通过。
* **最小数据原则**：存证对象是病历的某一个版本，一版本一存证，历史版本可追溯。

> 术语与边界见 [GLOSSARY.md](GLOSSARY.md) 与 [ADR-0003](docs/adr/0003-chain-minimal-data.md)。

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

### 技术栈

<div align="center">
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue_3.3-35495E?style=for-the-badge&amp;logo=vuedotjs&amp;logoColor=4FC08D" alt="Vue 3.3" /></a>
  <a href="https://www.typescriptlang.org/"><img src="https://img.shields.io/badge/TypeScript_5.0-3178C6?style=for-the-badge&amp;logo=typescript&amp;logoColor=white" alt="TypeScript 5.0" /></a>
  <a href="https://vite.dev/"><img src="https://img.shields.io/badge/Vite_8-646CFF?style=for-the-badge&amp;logo=vite&amp;logoColor=white" alt="Vite 8" /></a>
  <a href="https://element-plus.org/"><img src="https://img.shields.io/badge/Element_Plus-409EFF?style=for-the-badge" alt="Element Plus" /></a>
  <a href="https://pinia.vuejs.org/"><img src="https://img.shields.io/badge/Pinia-FFD859?style=for-the-badge&amp;logo=pinia&amp;logoColor=black" alt="Pinia" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring_Boot_2.5.15-6DB33F?style=for-the-badge&amp;logo=springboot&amp;logoColor=white" alt="Spring Boot 2.5.15" /></a>
  <a href="https://fisco-bcos-documentation.readthedocs.io/"><img src="https://img.shields.io/badge/FISCO--BCOS_2.x-1A9CFF?style=for-the-badge" alt="FISCO-BCOS 2.x" /></a>
  <a href="https://soliditylang.org/"><img src="https://img.shields.io/badge/Solidity-363636?style=for-the-badge&amp;logo=solidity&amp;logoColor=white" alt="Solidity" /></a>
  <a href="https://www.mysql.com/"><img src="https://img.shields.io/badge/MySQL_8.0-4479A1?style=for-the-badge&amp;logo=mysql&amp;logoColor=white" alt="MySQL 8.0" /></a>
  <a href="https://redis.io/"><img src="https://img.shields.io/badge/Redis-DC382D?style=for-the-badge&amp;logo=redis&amp;logoColor=white" alt="Redis" /></a>
</div>

| 层 | 技术 |
| --- | --- |
| 前端 | Vue 3.3 + TypeScript 5.0 + Element Plus + Vite 8 + Pinia |
| 后端 | Spring Boot 2.5.15（RuoYi 3.8.7，Maven 多模块，Java 8 编译目标） |
| 区块链 | FISCO-BCOS Java SDK 2.9.1 + Solidity 合约（`MedicalEvidence`、`MedicalPlatform`） |
| 存储 | MySQL 8.0（库名 `meditrust`）+ Redis |

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

### 目录结构

```text
HRIP_Backend_match/   后端 Maven 多模块，ruoyi-admin 为启动模块
  └─ sql/             建库、初始化与增量升级脚本
ruoyi-web-vue3-ts/    前端 Vue 3 + TypeScript
  └─ e2e/             Playwright 存证链路回归
docs/                 技术方案、ADR、调研与修复记录
GLOSSARY.md           领域术语表
一键启动.bat          本机一键启动脚本
```

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 快速开始 -->
## 快速开始

下面是在本地把项目跑起来的步骤。

### 环境要求

* JDK 11（`一键启动.bat` 优先用 `JAVA_HOME` 下的 `java.exe`，否则用 PATH 上的 `java.exe`；Maven 编译目标为 Java 8）
* Maven 3.x（仓库未附带 wrapper）
* Node.js `^20.19.0 || >=22.12.0`（Vite 8 的要求）
* MySQL 8.0、Redis（默认 `127.0.0.1:6379`）
* FISCO-BCOS 2.x 节点，默认 `127.0.0.1:20200`、群组 `1`

### 安装步骤

1. 克隆仓库
   ```sh
   git clone https://github.com/zhengcookie/Ruoyi-MediTrust.git
   cd Ruoyi-MediTrust
   ```
2. 配置环境变量：复制模板并填写真实值（`local.env.bat` 已在 `.gitignore` 中，请勿提交）
   ```bat
   copy local.env.bat.example local.env.bat
   ```
   模板包含 `DB_PASSWORD`、`DRUID_PASSWORD`、`JWT_SECRET`、`MAIL_*`。一键启动预检还要求：

   | 变量 | 用途 |
   | --- | --- |
   | `MEDITRUST_SIGN_MASTER_KEY` | 医生签名私钥加密托管的主密钥 |
   | `MEDITRUST_RECORD_KEY` | 病历内容字段加密（ENC:v1）的主密钥 |
   | `FISCO_EVIDENCE_ADDRESS` | 已部署的存证合约地址（非空，`0x` 开头 40 位 hex） |

   非本地演示（`MEDITRUST_LOCAL_DEMO` 未设为 `true`）时还必须提供 `MAIL_USERNAME`、`MAIL_PASSWORD`，且 `MEDITRUST_EXPOSE_VERIFICATION_CODE` 不能为 `true`。离线演示可直接复制 `deploy/local-demo/local-demo.env.example.bat` 为 `local.env.bat`（模板里的 `CHANGE_ME` 占位值会被预检拒绝）。详见 [密钥与配置安全管理](docs/fixes/secrets-management.md)。
3. 准备数据库
   * 已有的 `meditrust` 库：在 `HRIP_Backend_match/sql/` 下按序号执行 `upgrade_t*.sql` 增量升级脚本（幂等，可重复执行）；其中 T3 依赖 T2，T5 依赖 T2/T3，T10 依赖 T1/T2 且执行前需先看 [医疗身份基线](docs/medical-identity-baseline.md) 的检查清单。
   * 全新环境：仓库目前**没有**可直接从零建库的完整基线脚本。`ry_20231130.sql` 与 `quartz.sql` 只建 RuoYi 基础表，`upgrade_t*.sql` 又假设 `info`、`appointments`、`medical_record` 等业务表已存在，因此需要向维护者索取一份当前库的基线备份（`meditrust_backup_*.sql` 已被 `.gitignore` 忽略，不在版本库中）。

   > `meditrust-chain.sql` 已标注为非权威脚本（历史导出），不要用它初始化或覆盖数据库。
4. 构建并启动后端
   ```powershell
   cd HRIP_Backend_match
   mvn -DskipTests package
   java -jar ruoyi-admin\target\ruoyi-admin.jar
   ```
   后端监听 `http://localhost:8085`。启动前需加载环境变量：在 cmd 中先执行 `call ..\local.env.bat`，再运行 `java -jar`。
5. 启动前端
   ```powershell
   cd ruoyi-web-vue3-ts
   npm install
   npm run dev
   ```
   打开 `http://localhost:5173`。开发服务器把 `/dev-api` 代理到 `http://localhost:8085`。

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 使用指南 -->
## 使用指南

**角色与入口**

| 角色 | 能做什么 |
| --- | --- |
| 医生端 | 首页统计、个人信息、挂号预约审批、患者管理、电子病历管理（创建病历 → 签署 → 上链存证 → 验真） |
| 患者端 | 挂号预约、我的病历（查看、验真） |
| 公共端 | 注册、登录、健康大屏，以及 RuoYi 自带的系统管理能力 |

**存证与验真怎么走**

1. 医生创建并完成病历，按固定字段顺序规范化后计算 SHA-256（`contentHash`）。
2. 医生签署后写入链上存证合约；链上只保存哈希、签名、公钥与元数据，**病历正文不上链**。
3. 验真要求三项同时成立：重算哈希与链上一致、签名有效、链上有该证据。
4. 存证状态：`PENDING`（已落库待上链）→ `EVIDENCED`（交易成功）或 `FAILED`（失败需人工重投）。

**更多文档**

* [架构决策记录](docs/adr/)
* [领域术语表](GLOSSARY.md)
* [医疗身份基线](docs/medical-identity-baseline.md)
* [FISCO-BCOS 文档导航](<FISCO-BCOS 文档导航.md>)

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

### 界面展示

以下截图来自 `ruoyi-web-vue3-ts/e2e/screenshots/` 的存证链路回归：

**医生端 · 病历管理（已上链存证）**

![医生端病历管理][product-screenshot]

**验真结果弹窗（哈希一致、签名有效、链上回执）**

![病历验真弹窗][verify-screenshot]

**患者端 · 我的病历**

![患者端我的病历][patient-screenshot]

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

### 一键启动

配置好环境变量并构建好前后端后，可直接运行根目录的 `一键启动.bat`：

* 工程根目录按脚本自身位置解析，JDK 取 `JAVA_HOME\bin\java.exe` 或 PATH 上的 `java.exe`，不再写死本机路径。
* 启动前先跑 `scripts/oneclick-preflight.ps1`，一次性检查：`local.env.bat` 与必需密钥/变量、JDK、Node/npm、MySQL 端口、Redis、FISCO 节点、SDK 证书（`ca.crt`/`sdk.crt`/`sdk.key`）与账户私钥、后端 `ruoyi-admin.jar`、前端 `dist/index.html` 与 `node_modules`。缺任何一项就列出全部缺项并退出（exit 1），不启动任何服务；全部通过后才启动后端 8085 与前端 5173（`vite preview` 托管已构建的 `dist`，`/prod-api` 代理到 8085）。
* 预检只判断依赖是否可达与产物/证书是否存在，不验证数据库口令或链上合约是否有效；后端启动时还有 `MediTrustStartupSelfCheck` 校验必需配置。

先构建产物（新克隆的工作区没有 `target`/`dist`，预检会提示）：

```bat
cd HRIP_Backend_match && mvn -pl ruoyi-admin -am package -DskipTests
cd ..\ruoyi-web-vue3-ts && npm ci --legacy-peer-deps && npm run build:prod
```

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

### 测试与检查

| 位置 | 命令 |
| --- | --- |
| 后端 | `mvn test`（在 `HRIP_Backend_match/` 下） |
| 前端类型检查 | `npm run type-check` |
| 前端单元测试 | `npm test` |
| 前端 Lint | `npm run lint:check` |
| 存证链路 E2E | 见 [e2e/README.md](ruoyi-web-vue3-ts/e2e/README.md)（Playwright，需要前后端与链全部在跑） |

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 路线图 -->
## 路线图

- [x] 病历存证与验真闭环（创建 → 签署 → 上链 → 验真）
- [x] 医生端 / 患者端界面与 Playwright 存证链路回归
- [x] CI 门禁：后端单测、前端 lint / type-check / 单测 / 生产构建
- [ ] AI 病历助手：仅对授权数据生成摘要 / 提醒，不写入诊断结论、不绕过权限、不直连链私钥

计划与优先级见 [项目升级实施方案](docs/upgrade/项目升级实施方案.md)，已知问题与提议见 [open issues](https://github.com/zhengcookie/Ruoyi-MediTrust/issues)。

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 参与贡献 -->
## 参与贡献

欢迎提交 Issue 和 Pull Request，任何贡献都很有价值。

1. Fork 本仓库
2. 创建你的分支（`git checkout -b feature/AmazingFeature`）
3. 提交改动（`git commit -m 'Add some AmazingFeature'`）
4. 推送到分支（`git push origin feature/AmazingFeature`）
5. 打开 Pull Request

提交前请在本地跑通「测试与检查」里的命令；CI 会在 PR 上执行后端单测与前端 lint / type-check / 单测 / 生产构建。

### 贡献者

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=zhengcookie/Ruoyi-MediTrust" alt="contrib.rocks image" />
</a>

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 许可证 -->
## 许可证

本项目基于 [MIT License](LICENSE) 开源。Copyright (c) 2025-2026 zhengcookie。

前端目录 `ruoyi-web-vue3-ts/` 保留了上游 RuoYi-Vue3 的 MIT 许可证（Copyright (c) 2023 黄龙）。

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 联系 -->
## 联系

zhengcookie — [GitHub @zhengcookie](https://github.com/zhengcookie)

项目地址：[https://github.com/zhengcookie/Ruoyi-MediTrust](https://github.com/zhengcookie/Ruoyi-MediTrust)

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- 致谢 -->
## 致谢

- [RuoYi](https://www.ruoyi.vip) — 提供基础框架
- [FISCO-BCOS](https://github.com/FISCO-BCOS/FISCO-BCOS) — 提供开源联盟链平台（本项目使用 2.x 节点）
- [FISCO-BCOS Java SDK](https://github.com/FISCO-BCOS/java-sdk) — 提供与链节点交互的 Java SDK（本项目使用 2.9.1）

<p align="right">(<a href="#readme-top">返回顶部</a>)</p>

<!-- MARKDOWN LINKS & IMAGES -->
[product-screenshot]: ruoyi-web-vue3-ts/e2e/screenshots/03-doctor-evidenced.png
[verify-screenshot]: ruoyi-web-vue3-ts/e2e/screenshots/04-doctor-verify-dialog.png
[patient-screenshot]: ruoyi-web-vue3-ts/e2e/screenshots/05-patient-my-medical.png
