# MediTrust local-demo runbook

Fictional demo only. No real patient data (`@example.invalid` emails, `demo_*` accounts). No real SMTP/mail delivery. No AI entry or AI promises; no user-held private keys.

This is the operator/judge runbook for the offline full-stack demo: one-click start, repeatable seed, 10-step UI smoke, expected fail-closed and degradation behavior, key handling, and the frontend build/e2e gates.

## What this delivers
- **Local-demo mode**: no real SMTP send; registration/forgot-password complete offline when the verification code is explicitly exposed to the caller.
- **Startup fail-fast self-check** for missing DB / JWT / sign / record / FISCO-address config and unsafe mail/expose policy, with an explicit missing-item list.
- **Repeatable seed/reset**: fictional demo accounts (BCrypt) + one complete record (`900001`) through sign → evidence → verify.
- **One-click start** (`一键启动.bat`) plus a **10-step judge UI smoke**; chain and mail degrade honestly instead of faking success.
- **Two master keys** with backup/rotation runbooks; clear boundary between a real on-chain receipt and a local demo marker.

## Repo layout & prerequisites
- The one-click script hardcodes `PROJ=D:\RUOYI_medical_trust\Ruoyi-MediTrust` and runs the backend jar from that main checkout. Agent worktrees under `D:\wt\medi\*` are isolated implementation checkouts, **not** the demo runtime.
- Before a live demo, the integrated branch `spec/issue-82-trust-mainline` must be present in the main checkout and the backend jar built, because the script starts `HRIP_Backend_match\ruoyi-admin\target\ruoyi-admin.jar`:
  ```bat
  cd /d D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match
  D:\tools\apache-maven-3.9.16\bin\mvn.cmd -pl ruoyi-admin -am package -DskipTests
  ```
  (JDK 11, Maven 3.9+; `D:\tools\apache-maven-3.9.16` is the known-good path on this machine.) If the main checkout is on another branch (for example `chore/vue35-vue-tsc-upgrade`), switch/merge first — otherwise the jar and frontend dev server do not match the integrated code.
- MySQL 8 on `localhost:3306`, database `meditrust`. All schema SQL lives under `HRIP_Backend_match/sql/`. For a fresh DB import `HRIP_Backend_match/sql/ry_20231130.sql` (plus `quartz.sql` for the Quartz tables), then apply the upgrades in order: `upgrade_t1_identity.sql`, `upgrade_t2_medical_model.sql`, `upgrade_t3_record_evidence.sql`, `upgrade_t4_admin_menu.sql`, `upgrade_t5_diagnosis_v2.sql`, `upgrade_t8_audit_log.sql`, `upgrade_t10_identity_seam.sql`, `upgrade_t11_authorization_identity.sql`. `upgrade_t5_diagnosis_v2.sql` and `upgrade_t11_authorization_identity.sql` are idempotent and repeatable (information_schema guards, dict `WHERE NOT EXISTS`, version/auth sys-column backfill); the other upgrades are one-time. `upgrade_t11_authorization_identity.sql` adds `patient_sys_user_id` / `doctor_sys_user_id` / `granted_by_sys_user_id` to `medical_record_authorization` and backfills them from `medical_user_profile`, then verifies no NULL remains — apply it to any existing database before relying on record authorization (seeing `Unknown column doctor_sys_user_id` means t11 is missing; old authorization rows are not recognized by the new checks until backfilled) — check existing objects before re-running on an old database. Demo seed data is separate (`deploy/local-demo/seed-demo.sql`, below). If the records list/detail 500s with `Unknown column 'diagnoses'`, `'template_version'`, or `'canonical_version'`, the database is missing t5: apply `HRIP_Backend_match/sql/upgrade_t5_diagnosis_v2.sql` (safe to re-run).
- Redis on `localhost:6379` is required for login/token at runtime. The script tries to start it (scheduled task `RedisMediTrust`, or a local `redis-server.exe`); if that fails, start Redis manually before the UI smoke. A FISCO-BCOS node on `127.0.0.1:20200` is **optional**: without it the backend still starts and on-chain features degrade (see Degradation).

## 1) Configure env
Copy `deploy/local-demo/local-demo.env.example.bat` to repo-root `local.env.bat` (gitignored) and edit:
- `DB_PASSWORD` — real local MySQL password. `DB_URL` / `DB_USERNAME` are optional overrides (`application-druid.yml` defaults to `localhost:3306/meditrust` + `root`).
- `JWT_SECRET` — the dev default is fine for an offline demo; use a long random secret otherwise.
- `MEDITRUST_SIGN_MASTER_KEY` **must** be `MediTrustDemoMasterKey_2026_32B!` — the seed wraps the doctor private key with this exact value.
- `MEDITRUST_RECORD_KEY` — a valid, stable key (the example ships a fake 64-hex). Required non-empty by the self-check; protects ENC:v1 fields (settings via `meditrust.record.key` — YAML, env `MEDITRUST_RECORD_KEY`, or `--meditrust.record.key=...` — are all honoured; explicit argument > env > JVM system property > Spring property). Keep it stable for a given demo DB and back it up separately. New and updated record fields are encrypted automatically on write by the MyBatis type handler, and reads transparently decrypt `ENC:v1` or pass plaintext through, so a fresh plaintext `seed-demo.sql` works with the example value. Bulk backfill of existing plaintext rows is opt-in and OFF by default: set `MEDITRUST_RECORD_MIGRATE=true` (or `--meditrust.record.migrate=true`) for one startup to run `MedicalRecordEncryptionMigrator` (idempotent, transactional via `TransactionTemplate` so any failure rolls back the whole migration; it skips already-`ENC:v1` rows and does not touch `content_hash`, signatures, evidence rows, or version numbers), then remove the flag. With the flag unset, startup never bulk-encrypts; existing plaintext rows stay readable.
- `FISCO_EVIDENCE_ADDRESS` — required non-empty by the self-check even when the node is offline; the example zero address is an offline placeholder (evidence degrades). Set a real deployed address plus a reachable node/certs for on-chain verify. `FISCO_NODES` / `FISCO_CERT_PATH` are optional (defaults `127.0.0.1:20200`, `ruoyi-admin/src/main/resources/conf`).
- Switches: `MEDITRUST_LOCAL_DEMO=true`, `MEDITRUST_EXPOSE_VERIFICATION_CODE=true`, `MEDITRUST_STARTUP_FAIL_FAST=true`.
- Mail vars are unused in local-demo (`VerificationMailService` returns before SMTP). For a non-local-demo deployment, `MEDITRUST_LOCAL_DEMO=false` requires `MAIL_USERNAME` + `MAIL_PASSWORD`, and expose-code must stay `false` (startup self-check rejects the unsafe combination).

## Keys (summary)
Two independent master keys. Full procedure: `docs/key-management-runbook.md` and `docs/record-encryption-migration.md`.

| Key | env / property | Protects | If lost |
|---|---|---|---|
| Sign master | `MEDITRUST_SIGN_MASTER_KEY` / `meditrust.evidence.sign-master-key` | AES-GCM wrapping of the doctor EC private key (`medical_user_profile.sign_priv_key_cipher`; public key `sign_pub_key`) | Cannot unwrap doctor keys or make new signatures; existing on-chain verify via public key + contentHash is unaffected. Recover from backup or doctor re-registration. Must match the seed value. |
| Record key | `MEDITRUST_RECORD_KEY` / `meditrust.record.key` | ENC:v1 fields: `medical_record.registration_info / past_medical_history / current_medical_history / diagnoses` and `medical_record_version.snapshot` | Encrypted fields are permanently undecryptable. `content_hash`, signatures, evidence rows and the version chain are unaffected. |

Back both keys up separately from the database; record fingerprints, never the secret itself. There is no automatic online rotation and no BYOK/user-held key: rotation is an offline maintenance window (one-time re-wrap / re-encrypt). Dry-run the rotation primitives with:
```bat
mvn -pl ruoyi-system -Dtest=KeyRotationDryRunTest test
```
Demo uses fake keys and fictional data only.

## 2) Seed / reset demo data (repeatable)
```bat
mysql --default-character-set=utf8mb4 -uroot -p -D meditrust < deploy\local-demo\seed-demo.sql
```
The script deletes the demo ID range `900001-900003` then re-inserts, so repeat runs return the same state.

| role | username | password | email |
|---|---|---|---|
| patient | `demo_patient` | `DemoPatient@2026` | demo_patient@example.invalid |
| doctor  | `demo_doctor`  | `DemoDoctor@2026`  | demo_doctor@example.invalid |
| admin   | `demo_admin`   | `DemoAdmin@2026`   | demo_admin@example.invalid |

Seeded chain-ready demo: one EVIDENCED record (`id=900001`, version 1) with stored content hash, doctor signature and an evidence row. Its receipt marker `demo-local-seed-not-onchain` is a **local demo marker, not a real chain transaction**.

## 3) Start and health checks
Recommended: double-click repo-root `一键启动.bat`. It checks MySQL 3306, attempts to start Redis 6379 and (via WSL) FISCO 20200 — missing FISCO/WSL is WARN-only — then starts the backend jar on 8085 (`start /D ...\HRIP_Backend_match ... call local.env.bat && java -jar ruoyi-admin\target\ruoyi-admin.jar`) and the frontend on 5173 (`npm run dev`). Allow 1-3 minutes warmup.

Manual backend (from `HRIP_Backend_match`, env loaded): `java -jar ruoyi-admin\target\ruoyi-admin.jar`, or `mvn -pl ruoyi-admin spring-boot:run`.

| Check | Expected |
|---|---|
| Backend `http://localhost:8085` | log contains `MediTrust 启动自检通过`; login/captcha endpoint returns no 5xx |
| Frontend `http://localhost:5173` | login page loads and proxies API to 8085 |
| MySQL 3306 / Redis 6379 | reachable; login and token need both |
| FISCO 20200 | optional; absent node degrades evidence, not backend startup |

Missing required config fails fast with an `IllegalStateException` whose message starts `MediTrust 启动自检失败` and lists every missing item. The self-check validates configuration presence, not live DB/chain connectivity.

## 4) 10-step offline smoke (judge UI path)
1. **Self-check pass**: start with demo env; no missing-config exception; log shows startup self-check passed.
2. **Login page / health**: open `http://localhost:5173` (or hit backend); no 5xx.
3. **Offline register code**: on the register screen enter a new fictional email + password, send code; with local-demo + expose enabled the response/UI carries `verificationCode`; no real email is sent.
4. **Complete registration**: submit code + account info; registration succeeds.
5. **Login**: `demo_patient` / `DemoPatient@2026`.
6. **Appointment**: patient creates/views an appointment with fictional hospital/department/doctor (or use seeded data).
7. **Record**: doctor `demo_doctor` / `DemoDoctor@2026` creates and completes a record for the patient (or open seeded record `900001`).
8. **Sign + evidence**: doctor signs/completes then stores evidence. On-chain success requires a reachable node, the deployed evidence contract and a real tx; otherwise the UI must show the degraded/local-receipt state — do not claim on-chain success when the node is down.
9. **Verify + visibility**: open the record verify view; confirm hash/signature/receipt are shown, or the explicit degraded/local marker; also confirm authorization grant/revoke and the patient/doctor audit-access (`my/auditLogs`) records are visible. Keep these notice blocks on screen during judging; if a notice is missing, treat it as a demo defect rather than verbally claiming it.
10. **Reset repeatability**: re-run `seed-demo.sql` and restart/check the app; demo accounts and record `900001` return to the same known state.

## Degradation
- **Chain down**: the FISCO SDK/client is lazy-loaded, so the backend starts and login, appointment, record, diagnosis and local sign flows work. Evidence store/verify return `available=false` / a local receipt marker instead of a 500. The seeded marker is not a real tx; real on-chain verify needs a running node, the deployed contract and an actual stored transaction.
- **Mail down**: local-demo sends nothing; the code is returned via `/sendCode` only when `MEDITRUST_EXPOSE_VERIFICATION_CODE=true`. With local-demo off and SMTP unconfigured, `/sendCode` fails closed with `邮箱服务未配置，请设置环境变量 MAIL_USERNAME / MAIL_PASSWORD` and no code is exposed.
- **MySQL / Redis**: no offline degrade — both are required for the login/token path.

## Expected fail-closed behavior
- Local-demo OFF and SMTP missing: `/sendCode` fails with the "邮箱服务未配置" message and no verification code is exposed.
- Expose-code ON while local-demo is OFF: startup self-check rejects the configuration.
- Missing DB password / JWT / sign key / record key / FISCO evidence address: startup fails and names the missing items.

## Registration and captcha notes
- `sys.account.registerUser=false` does NOT block medical registration. The stock RuoYi `SysRegisterController` `/register` is commented out and gated by that flag; the active medical endpoint is `BlockController.register` `POST /register` (`ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/BlockController.java:91-95`), taking the `Info` body plus a `code` request param and verifying the email code via `VerificationCodeService` without checking `registerUser`. With local-demo + expose on, offline registration works with the code returned by `/sendCode`.
- Login captcha is arithmetic and Redis-backed: `GET /captchaImage` returns `{uuid,img,captchaEnabled}`; the answer is the expression result, stored in Redis db0 at key `captcha_codes:<uuid>` as a JSON string (for example `"63"`), with roughly a 2-minute TTL and single-use deletion after one validate attempt (expired or wrong code returns `验证码已失效` or `验证码错误`). Judges solve it in the browser UI. For scripted/headless API smoke in dev/test only, fetch a fresh captcha and read the server-side answer from local Redis immediately (`redis-cli -n 0 GET captcha_codes:<uuid>`); never use this against environments you do not own.

## Frontend gates and e2e
- Install with `npm ci --legacy-peer-deps` in `ruoyi-web-vue3-ts`. The pre-existing peer conflict is `pinia@2.3.1` (resolved from `^2.0.29`) requiring `vue ^2.7 || ^3.5.11` while the project locks `vue ~3.3.4`; `--legacy-peer-deps` installs from the lockfile without changing `package.json`/`package-lock.json`. Vue 3.5 / vue-tsc toolchain alignment is tracked separately on `chore/vue35-vue-tsc-upgrade`.
- Gates: `npm run lint:check` (0 errors; warnings are pre-existing `any`/prettier/unused), `npm run type-check`, `npm run test` (vitest; currently no unit test files, `--passWithNoTests`), `npm run build:prod` (runs type-check + vite production build).
- Playwright e2e is a **separate manual pre-demo regression**, not CI and not the judge path: see `ruoyi-web-vue3-ts/e2e/README.md` (independent npm project; accounts `testdoc` doctor info id 2 / `zheng` patient info id 3, password `Test123456`). It needs the live stack; `e2e/tests/seed.ts` only prepares data — sign/evidence/verify are clicked through the UI.

## Known boundaries / follow-ups
- All data is fictional; during judging use only the browser UI (no CLI/DB access).
- No AI features or promises; no user-held keys.
- Seeded evidence is a local marker unless a real chain transaction exists.
- Startup self-check verifies configuration presence, not live DB/chain connectivity.
- The record list is server-side role-scoped: `BlockServiceImpl.getMedicalRecordList` returns `selectByPatientSysUserId` for patients, own plus explicitly authorized records for doctors, and an empty list for other roles (admin uses the separate `/admin/*` metadata/audit/evidence endpoints); record detail additionally passes through `MedicalAccessPolicy.canViewMedicalRecord` and writes a `SENSITIVE_VIEW` / `ACCESS_DENIED` audit row. In a single-doctor/single-patient demo dataset both demo logins can legitimately see the same records because they are the two parties on them — expected, not a cross-tenant leak. The negative case (an unrelated second account seeing 0 records / 403) is covered by `T1AccessControlTest`, `MedicalAccessPolicyTest`, `MedicalActorResolverTest`, and `LoginIdContractTest`; the judge UI stays on the seeded demo accounts.
- Toolchain follow-ups: vue 3.5 + vue-tsc upgrade on its own branch; `e2e/README.md` still mentions the old main-project Vite version (the main app is now Vite 8) — docs-only staleness.
