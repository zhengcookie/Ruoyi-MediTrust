<div align="center">

# Ruoyi-MediTrust · 云链·医问

**Electronic medical records you can actually verify — signed, anchored on a consortium chain, and provably untampered.**

[English](README.en.md) · [简体中文](README.md) · [日本語](README.ja.md)

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/zhengcookie/Ruoyi-MediTrust/ci.yml?branch=main&style=for-the-badge&label=CI" alt="CI" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/stargazers"><img src="https://img.shields.io/github/stars/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Stars" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/network/members"><img src="https://img.shields.io/github/forks/zhengcookie/Ruoyi-MediTrust?style=for-the-badge&logo=github" alt="Forks" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://img.shields.io/github/contributors/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Contributors" /></a>
<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues"><img src="https://img.shields.io/github/issues/zhengcookie/Ruoyi-MediTrust?style=for-the-badge" alt="Issues" /></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="License: MIT" /></a>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust"><img src="docs/assets/hero-en.svg" alt="Ruoyi-MediTrust hero" width="100%" /></a>

<p align="center">
  <b>Built on</b> RuoYi · Vue 3 · Spring Boot · FISCO-BCOS 2.x · Solidity
</p>

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=enhancement">✨ Feature request</a> · <a href="https://github.com/zhengcookie/Ruoyi-MediTrust/issues/new?labels=bug">🐛 Report a bug</a> · <a href="#quick-start">🚀 Quick start</a>

</div>

---

## Why this project

> A medical record is only as trustworthy as the proof behind it. This project closes the loop: **create → sign → anchor on-chain → verify**, so a record can be checked against a chain that nobody, including the platform operator, can silently rewrite.

- **Minimal on-chain data** — the chain stores only `SHA-256` content hash, signature, public key and metadata. Patient text stays in the application database. See [ADR-0003](docs/adr/0003-chain-minimal-data.md).
- **Triple verification** — `hashMatch ∧ signatureValid ∧ chainReceipt` must all hold. A tampered local database alone cannot pass.
- **One version, one anchor** — each medical-record version is normalized by fixed field order, hashed, signed and anchored. History is traceable.
- **Role-separated access** — doctors create/sign/anchor; patients view/verify; the access policy denies administrators record-body access.
- **Reproducible locally** — one-click launcher with a fail-fast preflight that checks ports, keys, certificates and build artifacts before starting anything.

<sub>Terminology and trust boundaries: [GLOSSARY.md](GLOSSARY.md) · [medical identity baseline](docs/medical-identity-baseline.md)</sub>

---

## Screenshots

<p align="center"><sub>Captured from the Playwright evidence-chain regression in <code>ruoyi-web-vue3-ts/e2e/</code>.</sub></p>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/03-doctor-evidenced.png" alt="Doctor · evidencing" width="100%" />
      <br /><sub><b>Doctor · medical records</b><br />Create → sign → anchor, with per-version status</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/04-doctor-verify-dialog.png" alt="Verification dialog" width="100%" />
      <br /><sub><b>Verification dialog</b><br />Hash match + signature validity + chain receipt</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/05-patient-my-medical.png" alt="Patient records" width="100%" />
      <br /><sub><b>Patient · my records</b><br />View records and verify anchors</sub>
    </td>
    <td align="center" width="50%">
      <img src="ruoyi-web-vue3-ts/e2e/screenshots/06-patient-verify-dialog.png" alt="Patient verification" width="100%" />
      <br /><sub><b>Patient · verify</b><br />Same trust check from the patient side</sub>
    </td>
  </tr>
</table>

---

## How verification works

```
  Doctor                    Application                    FISCO-BCOS chain
    |                            |                                 |
    |-- create record ---------->|                                 |
    |                            |-- canonicalize (fixed fields)   |
    |                            |-- SHA-256 -> contentHash        |
    |<-- sign (ECDSA) -----------|                                 |
    |-- /evidenceMedicalRecord ->|-- storeEvidence(tx) ----------->|
    |                            |-- check receipt.status ---------|
    |                            |<-- tx hash / block / address ----|
    |                            |                                 |
    |-- GET /verifyMedicalRecord |                                 |
    |                            |-- recompute hash -------------->|
    |                            |-- verify signature (local key)  |
    |                            |-- queryEvidence --------------->|
    |                            |<-- trusted = all three hold -----|
```

**Status flow:** `PENDING` → `EVIDENCED` (success) or `FAILED` (manual retry).

**Precise guarantees** (worth reading, because weaker claims are easy to make):

- Verification uses the locally stored public key (evidence record, falling back to the doctor profile key); the chain-returned public key is **not** used or compared.
- The on-chain signature is compared with the local one **only when the chain signature is non-empty**. `storeEvidence` does not require a non-empty signature, so a matching hash with an empty chain signature can still yield `trusted=true`.
- Field-level encryption (`ENC:v1`) covers record text and version snapshots; pre-existing plaintext rows stay plaintext until the opt-in migration runs.

---

## Feature matrix

| Module | Highlights |
| --- | --- |
| **Doctor console** | Dashboard, appointment approval, patient management, record create/sign/anchor/verify |
| **Patient console** | Appointment booking, my records, independent verification |
| **Chain layer** | `MedicalEvidence` / `MedicalPlatform` Solidity contracts, SDK 2.9.1, single-group 2.x node |
| **Trust controls** | RBAC, access policy (admins cannot read record bodies), authorization + audit log, field encryption |
| **Engineering** | Maven multi-module backend, Vue 3 + TypeScript frontend, CI gates, Playwright evidence E2E |

---

## Tech stack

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

| Layer | Technology |
| --- | --- |
| Frontend | Vue 3.5 + TypeScript 5.9 + Element Plus + Vite 8 + Pinia |
| Backend | Spring Boot 2.5.15 (RuoYi 3.8.7, Maven multi-module, Java 8 target) |
| Blockchain | FISCO-BCOS Java SDK 2.9.1 + Solidity contracts (`MedicalEvidence`, `MedicalPlatform`) |
| Storage | MySQL 8.0 (schema `meditrust`) + Redis |

---

## Quick start

### Requirements

- JDK 11 (the launcher uses `JAVA_HOME\bin\java.exe` or `java.exe` on `PATH`; Maven targets Java 8)
- Maven 3.x (no wrapper included)
- Node.js `^20.19.0 || >=22.12.0` (required by Vite 8)
- MySQL 8.0 and Redis (`127.0.0.1:6379` by default)
- A FISCO-BCOS 2.x node (`127.0.0.1:20200`, group `1` by default). The one-click preflight only warns when the node is unreachable: the backend still starts, but real on-chain evidence is unavailable.

### 1. Clone and configure

```sh
git clone https://github.com/zhengcookie/Ruoyi-MediTrust.git
cd Ruoyi-MediTrust
```

On Windows, copy the config template and fill in real values:

```bat
copy local.env.bat.example local.env.bat
```

The preflight requires, at minimum:

| Variable | Purpose |
| --- | --- |
| `MEDITRUST_SIGN_MASTER_KEY` | Master key for encrypted doctor signing keys |
| `MEDITRUST_RECORD_KEY` | Master key for field-level record encryption (`ENC:v1`) |
| `FISCO_EVIDENCE_ADDRESS` | Deployed evidence contract address (`0x` + 40 hex chars) |

Outside local-demo mode (`MEDITRUST_LOCAL_DEMO != true`), `MAIL_USERNAME` / `MAIL_PASSWORD` are required and `MEDITRUST_EXPOSE_VERIFICATION_CODE` must not be `true`. For an offline demo, copy `deploy/local-demo/local-demo.env.example.bat` instead (placeholder `CHANGE_ME` values are rejected). See [secrets management](docs/fixes/secrets-management.md).

### 2. Prepare the database

- Existing `meditrust` schema: run `upgrade_t*.sql` in `HRIP_Backend_match/sql/` in order (idempotent). T3 depends on T2, T5 on T2/T3, T10 on T1/T2 — read the [medical identity baseline](docs/medical-identity-baseline.md) checklist first.
- Fresh install: there is **no** complete from-scratch baseline script in the repo. Ask the maintainer for a current schema backup (`meditrust_backup_*.sql`, gitignored). `meditrust-chain.sql` is a historical export and must not be used to initialize the database.

### 3. Build and start manually

```powershell
cd HRIP_Backend_match
mvn -DskipTests package
java -jar ruoyi-admin\target\ruoyi-admin.jar     # http://localhost:8085

cd ..\ruoyi-web-vue3-ts
npm install
npm run dev                                       # http://localhost:5173
```

Load `local.env.bat` in the cmd session before starting the backend (`call ..\local.env.bat`). The dev server proxies `/dev-api` to `http://localhost:8085`.

### 4. One-click launcher (Windows)

Build artifacts first, then run `一键启动.bat` at the repository root:

```bat
cd HRIP_Backend_match && mvn -pl ruoyi-admin -am package -DskipTests
cd ..\ruoyi-web-vue3-ts && npm ci --legacy-peer-deps && npm run build:prod
```

The launcher runs `scripts/oneclick-preflight.ps1` and fails fast if any required variable, key, certificate, port or build artifact is missing; an unreachable FISCO node is a warning only. After starting the backend it polls `/captchaImage` until `8085` is ready (up to ~90s) before starting frontend `5173` (`vite preview`, `/prod-api` → `8085`), avoiding 502s from the proxy during Spring Boot warmup. Preflight checks availability and file presence only — it does not validate DB credentials or contract validity; `MediTrustStartupSelfCheck` covers startup config.

---

## Tests and checks

| Scope | Command |
| --- | --- |
| Backend | `mvn test` (in `HRIP_Backend_match/`) |
| Frontend type check | `npm run type-check` |
| Frontend unit tests | `npm test` |
| Frontend lint | `npm run lint:check` |
| Evidence E2E | [e2e/README.md](ruoyi-web-vue3-ts/e2e/README.md) (requires backend, frontend and chain running) |

---

## Roadmap

- [x] Evidence loop: create → sign → anchor → verify
- [x] Doctor / patient consoles and Playwright evidence regression
- [x] CI gates: backend unit tests, frontend lint / type-check / unit tests / production build
- [ ] AI medical-record assistant — authorized data only, no diagnostic conclusions, no permission bypass, no direct chain-key access

Priorities: [upgrade plan](docs/upgrade/项目升级实施方案.md) · known issues: [open issues](https://github.com/zhengcookie/Ruoyi-MediTrust/issues)

---

## Contributing

Contributions are welcome — issues and pull requests both matter.

1. Fork the repo and create a branch: `git checkout -b feature/AmazingFeature`
2. Commit: `git commit -m 'Add some AmazingFeature'`
3. Push: `git push origin feature/AmazingFeature`
4. Open a Pull Request

Run the checks above locally first; CI runs backend unit tests and frontend lint / type-check / unit tests / production build on every PR.

<a href="https://github.com/zhengcookie/Ruoyi-MediTrust/graphs/contributors"><img src="https://contrib.rocks/image?repo=zhengcookie/Ruoyi-MediTrust" alt="Contributors" /></a>

---

## License

MIT © 2025–2026 zhengcookie — see [LICENSE](LICENSE).
The frontend directory `ruoyi-web-vue3-ts/` retains upstream RuoYi-Vue3's MIT license (Copyright (c) 2023 黄龙).

---

## Contact & acknowledgments

[GitHub @zhengcookie](https://github.com/zhengcookie) · [Project home](https://github.com/zhengcookie/Ruoyi-MediTrust)

Thanks to [RuoYi](https://www.ruoyi.vip), [FISCO-BCOS](https://github.com/FISCO-BCOS/FISCO-BCOS) and the [FISCO-BCOS Java SDK](https://github.com/FISCO-BCOS/java-sdk).
