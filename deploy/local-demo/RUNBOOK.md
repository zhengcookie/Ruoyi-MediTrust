# MediTrust local-demo runbook (issue #83)

Fictional demo only. No real patient data. No real SMTP/mail delivery.

## What this delivers
- Local-demo mode: no real SMTP send; registration/forgot-password can complete when verification code is explicitly exposed.
- Startup fail-fast self-check for missing required config (DB/chain/sign/record keys) with clear missing-item message.
- Repeatable seed/reset: demo accounts (BCrypt) + one complete record -> sign -> evidence -> verify chain.
- 10-step smoke checklist for judges/operators.

## Preconditions
- JDK 11, Maven 3.9+, MySQL 8 (or compatible), FISCO-BCOS node reachable.
- Repo worktree: `D:\wt\medi\issue-83` (this ticket).
- DB `meditrust` created and base schema + upgrades applied (at least `sql/ry_20231130.sql`, `upgrade_t1_identity.sql`, `upgrade_t2_medical_model.sql`, `upgrade_t3_record_evidence.sql`, `upgrade_t10_identity_seam.sql` as required by your environment).

## 1) Configure env (local-demo)
Copy `deploy/local-demo/local-demo.env.example.bat` values into `local.env.bat` (or set env vars) and edit:
- `DB_PASSWORD` (real local DB password)
- `MEDITRUST_SIGN_MASTER_KEY` must be `MediTrustDemoMasterKey_2026_32B!` to match the seeded doctor key
- `MEDITRUST_RECORD_KEY` any non-empty placeholder
- FISCO vars if your node/certs/contracts differ (`FISCO_NODES`, `FISCO_CERT_PATH`, `FISCO_MEDICAL_CONTRACT`, `FISCO_EVIDENCE_CONTRACT`)

Local-demo switches (must be explicit):
- `MEDITRUST_LOCAL_DEMO=true`  -> no real SMTP connection/send.
- `MEDITRUST_EXPOSE_VERIFICATION_CODE=true` -> `/sendCode` returns `verificationCode` for UI/offline demo. Default is false (fail-closed).
- `MEDITRUST_STARTUP_FAIL_FAST=true` -> startup fails with missing-item list.

Non-local-demo safety:
- `MEDITRUST_LOCAL_DEMO=false` requires `MAIL_USERNAME` + `MAIL_PASSWORD` (fail-closed).
- `MEDITRUST_EXPOSE_VERIFICATION_CODE=true` is rejected when not local-demo.

## 2) Seed / reset demo data (repeatable)
Run:
```bash
mysql --default-character-set=utf8mb4 -uroot -p -D meditrust < deploy/local-demo/seed-demo.sql
```
The script deletes demo IDs (900001-900003 range) then re-inserts. Repeat runs produce the same demo state.

Demo accounts (fictional):
| role | username | password | email |
|---|---|---|---|
| patient | demo_patient | DemoPatient@2026 | demo_patient@example.invalid |
| doctor  | demo_doctor  | DemoDoctor@2026  | demo_doctor@example.invalid |
| admin   | demo_admin   | DemoAdmin@2026   | demo_admin@example.invalid |

Seeded chain-ready demo: one EVIDENCED medical record (id=900001, version 1) with stored content hash, doctor signature, and evidence row.

## 3) Start backend
From `HRIP_Backend_match`:
```bat
set JAVA_HOME=C:\Program Files\Java\jdk-11.0.2
set PATH=%JAVA_HOME%\bin;D:\tools\apache-maven-3.9.9\bin;%PATH%
mvn -pl ruoyi-admin spring-boot:run
```
Expected: startup succeeds when required env is present. Missing required items fail fast with:
`MediTrust 启动自检失败，缺少必需配置/依赖: ...`

## 4) 10-step offline smoke (judge UI path)
1. **Start self-check pass**: start backend with demo env; confirm no missing-config exception.
2. **Health/login page loads**: open frontend login page (or backend reachable) and confirm no 5xx.
3. **Register (offline email code)**: on register screen, enter new fictional email + password, click send code; because local-demo+expose is enabled, response includes `verificationCode` (UI can display for demo); no real email is sent.
4. **Complete registration**: submit code + account info; registration succeeds.
5. **Login**: login as `demo_patient` / `DemoPatient@2026`.
6. **Appointment**: patient creates/views an appointment (or use seeded appointment) with fictional hospital/department/doctor.
7. **Record**: doctor (`demo_doctor` / `DemoDoctor@2026`) creates/completes a medical record for the patient (or use seeded record 900001).
8. **Sign + evidence**: doctor signs/completes then stores evidence on chain (requires configured FISCO evidence contract and reachable node).
9. **Verify**: open verify view for the record; confirm hash/signature/chain receipt fields are shown. For seeded record 900001, hash/signature match; chain receipt depends on real chain containing the tx (seed inserts local evidence row for demo visibility).
10. **Reset repeatability**: re-run `seed-demo.sql`, restart/check app; demo accounts and seeded record return to the same known state.

## Expected fail-closed behavior
- Local-demo OFF and SMTP missing: `/sendCode` fails with "邮箱服务未配置，请设置环境变量 MAIL_USERNAME / MAIL_PASSWORD" and no code is exposed.
- Expose flag ON but local-demo OFF: startup fails (self-check rejects).
- Missing DB/chain/sign-master-key/record-key: startup fails with explicit missing item names.

## Notes / risks
- "No real SMTP send" in local-demo is enforced by `VerificationMailService` (returns before mail send). Registration still requires code verification; expose flag is required for offline UI completion.
- Startup self-check validates required config presence, not live DB/chain connectivity.
- Seeded evidence tx (`demo-local-seed-not-onchain`) is a local demo receipt marker; real on-chain verify requires an actual stored evidence tx on configured FISCO node.
- No AI, no user-held private keys. Demo data is fictional.
