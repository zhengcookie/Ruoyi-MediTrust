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
- The one-click script resolves the repo root from its own location (`%~dp0`) and uses the JDK from `JAVA_HOME` (or `java.exe` on PATH). It works in any checkout/worktree; there is no hardcoded project, JDK, Redis or WSL path.
- Before a live demo the backend jar and frontend `dist` must be built in the same checkout that holds the integrated branch (run the commands from that checkout's root):
  ```bat
  cd HRIP_Backend_match
  mvn -pl ruoyi-admin -am package -DskipTests
  cd ..\ruoyi-web-vue3-ts
  npm ci --legacy-peer-deps
  npm run build:prod
  ```
  JDK 11 + Maven 3.x on PATH (`JAVA_HOME` set) and Node `^20.19.0 || >=22.12.0`. A fresh worktree has no `target`, `dist`, `node_modules`, `secrets/fisco/conf` or `secrets/fisco/account` (all gitignored); the preflight names each missing one. The script serves the built `dist` via `npm run preview` on 5173 and proxies `/prod-api` to 8085, so the frontend does not need a dev server.
- MySQL 8 on `localhost:3306`, database `meditrust`. All schema SQL lives under `HRIP_Backend_match/sql/`. For a fresh DB import `HRIP_Backend_match/sql/ry_20231130.sql` (plus `quartz.sql` for the Quartz tables), then apply the upgrades in order: `upgrade_t1_identity.sql`, `upgrade_t2_medical_model.sql`, `upgrade_t3_record_evidence.sql`, `upgrade_t4_admin_menu.sql`, `upgrade_t5_diagnosis_v2.sql`, `upgrade_t8_audit_log.sql`, `upgrade_t10_identity_seam.sql`, `upgrade_t11_authorization_identity.sql`, `upgrade_t12_register_login_email.sql`, `upgrade_t13_contract_registry.sql`, `upgrade_t14_record_pubkey_snapshot.sql`. `upgrade_t13_contract_registry.sql` creates `medical_contract_registry` (at most one `ACTIVE_WRITE` per group enforced by unique generated column `active_write_guard`) and `medical_record_anchor_history`, and adds nullable/defaulted anchor/retry columns to `medical_record_evidence` (it backfills V1 as the initial `ACTIVE_WRITE` and fills NULL anchor columns from the majority existing non-seed `contract_address`, or from a session `@v1_contract_address` set beforehand — set `@v1_contract_address` explicitly on databases where that address differs from the deployed V1 address). It is idempotent and registered in `packaging/desktop/scripts/init-db.sh` and `apply-new-seeds.sh`; rollback steps (destructive to the new tables/columns only, back up first) are in `HRIP_Backend_match/sql/rollback_t13_contract_registry.sql` (`mysql -u root -p meditrust < HRIP_Backend_match/sql/rollback_t13_contract_registry.sql`, safe to run repeatedly, does not touch legacy columns). `upgrade_t12_register_login_email.sql` idempotently widens `sys_user.user_name` to VARCHAR(50) (only when narrower than 50, no data change) so it can hold the email used as the login name on medical registration; apply it to any existing database before registering with a 31–50 character email (without it registration fails with `Data too long for column 'user_name'` and rolls back, returning 400 real name binding incomplete), and repeat it with no effect when already >= 50. `upgrade_t5_diagnosis_v2.sql`, `upgrade_t11_authorization_identity.sql`, `upgrade_t12_register_login_email.sql` and `upgrade_t13_contract_registry.sql` are idempotent and repeatable (information_schema guards, dict `WHERE NOT EXISTS`, version/auth sys-column backfill); the other upgrades are one-time. `upgrade_t11_authorization_identity.sql` adds `patient_sys_user_id` / `doctor_sys_user_id` / `granted_by_sys_user_id` to `medical_record_authorization` and backfills them from `medical_user_profile`, then verifies no NULL remains — apply it to any existing database before relying on record authorization (seeing `Unknown column doctor_sys_user_id` means t11 is missing; old authorization rows are not recognized by the new checks until backfilled) — check existing objects before re-running on an old database. Demo seed data is separate (`deploy/local-demo/seed-demo.sql`, below). If the records list/detail 500s with `Unknown column 'diagnoses'`, `'template_version'`, or `'canonical_version'`, the database is missing t5: apply `HRIP_Backend_match/sql/upgrade_t5_diagnosis_v2.sql` (safe to re-run). `upgrade_t14_record_pubkey_snapshot.sql` (T04/#122, idempotent) adds nullable `medical_record_version.signer_pub_key`: signing freezes the doctor's current signing public key into that version; verification and evidence only trust this per-version snapshot and never fall back to the doctor profile's latest key. Old versions stay NULL (未固化, verify fails closed) until `HRIP_Backend_match/sql/backfill_t14_record_pubkey_snapshot.sql` is run: it backfills only from that version's own confirmed real-receipt evidence whose content_hash/doctor_signature match the version and whose public key is unique, leaves conflicting/ambiguous/evidence-less versions NULL, and prints backfilled/fixed/unfixed counts plus unfixed reasons (safe to re-run). Rollback: `HRIP_Backend_match/sql/rollback_t14_record_pubkey_snapshot.sql` (drops the snapshot column only; back up first). `upgrade_t15_audit_actor_identity.sql` (T07/#125, idempotent) adds nullable `medical_audit_log.actor_sys_user_id`: SIGN/EVIDENCE audit rows written from #125 on carry the authenticated sys_user_id so `/my/auditLogs` can show doctors only their own SIGN/EVIDENCE without masked-name collisions; legacy rows stay NULL and are not guessed by name. Apply it before deploying code that writes or filters by this column; registered in `packaging/desktop/scripts/init-db.sh` and `apply-new-seeds.sh`. Rollback: `HRIP_Backend_match/sql/rollback_t15_audit_actor_identity.sql` (drops that column only, back up first; roll back the mapper/code together).
- MySQL on `localhost:3306`, Redis on `localhost:6379`, the FISCO-BCOS node on `127.0.0.1:20200` and the FISCO SDK certificates/account key are all **required by the one-click preflight** (start them first). At runtime a stopped FISCO node still degrades gracefully instead of crashing the backend (see Degradation); the backend startup self-check itself only validates configuration presence, not live connectivity.

## 1) Configure env
Copy `deploy/local-demo/local-demo.env.example.bat` to repo-root `local.env.bat` (gitignored) and edit:
- `DB_PASSWORD` — real local MySQL password. `DB_URL` / `DB_USERNAME` are optional overrides (`application-druid.yml` defaults to `localhost:3306/meditrust` + `root`).
- `JWT_SECRET` — the dev default is fine for an offline demo; use a long random secret otherwise.
- `MEDITRUST_SIGN_MASTER_KEY` **must** be `MediTrustDemoMasterKey_2026_32B!` — the seed wraps the doctor private key with this exact value.
- `MEDITRUST_RECORD_KEY` — a valid, stable key (the example ships a fake 64-hex). Required non-empty by the self-check; protects ENC:v1 fields (settings via `meditrust.record.key` — YAML, env `MEDITRUST_RECORD_KEY`, or `--meditrust.record.key=...` — are all honoured; explicit argument > env > JVM system property > Spring property). Keep it stable for a given demo DB and back it up separately. New and updated record fields are encrypted automatically on write by the MyBatis type handler, and reads transparently decrypt `ENC:v1` or pass plaintext through, so a fresh plaintext `seed-demo.sql` works with the example value. Bulk backfill of existing plaintext rows is opt-in and OFF by default: set `MEDITRUST_RECORD_MIGRATE=true` (or `--meditrust.record.migrate=true`) for one startup to run `MedicalRecordEncryptionMigrator` (idempotent, transactional via `TransactionTemplate` so any failure rolls back the whole migration; it skips already-`ENC:v1` rows and does not touch `content_hash`, signatures, evidence rows, or version numbers), then remove the flag. With the flag unset, startup never bulk-encrypts; existing plaintext rows stay readable.
- `FISCO_EVIDENCE_ADDRESS` — required non-empty by the self-check and the one-click preflight even when the node is offline; the example zero address is an offline placeholder (evidence degrades; preflight prints a `[WARN]`). Set a real deployed address plus a reachable node/certs for on-chain verify. `FISCO_NODES` / `FISCO_CERT_PATH` / `FISCO_GROUP_ID` stay optional (defaults `127.0.0.1:20200`, `secrets/fisco/conf`, `1`; relative paths resolve from `HRIP_Backend_match`, and the group id must be a positive integer). Since #129 the runtime account is mandatory and has **no default filename**: `FISCO_ACCOUNT_FILE_PATH` must point at an existing **MEDITRUST encrypted hot account PEM** (armor `-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----`; generate and deploy per `../../docs/v2-governance-runbook.md`), and `FISCO_ACCOUNT_PASSWORD` must be non-blank (the preflight and the backend reject empty passwords; plaintext SDK PKCS#8 PEMs and the old leaked `0Admin_key_*.pem` account are rejected, never whitelisted). The one-click preflight checks the configured certificate folder (`ca.crt`/`sdk.crt`/`sdk.key`), the configured encrypted account PEM, and the password env presence (value never printed); it also warns if `FISCO_OWNER_PRIVATE_KEY` is present in the runtime environment — the owner key belongs on the offline ops machine only. Keep certificates and the encrypted key in the external gitignored `HRIP_Backend_match/secrets/fisco` directory (or another env-pointed external path); do not copy them into `src/main/resources`. They are not shipped in the repo or jar.
- Switches: `MEDITRUST_LOCAL_DEMO=true`, `MEDITRUST_EXPOSE_VERIFICATION_CODE=true`, `MEDITRUST_STARTUP_FAIL_FAST=true`. Any template value containing `CHANGE_ME` is rejected by the one-click preflight.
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
The script deletes the demo ID range `900001-900003` then re-inserts, so repeat runs return the same state. Its `appointments` column list follows the real schema (`meditrust-chain.sql` baseline + `upgrade_t2` + `upgrade_t10`); a schema drift there makes the script abort mid-way and leaves the demo without record `900001`.

Verify the seed against the real schema without touching the demo database (copies the schema into a scratch database, runs the seed twice, asserts both runs end in the same known state, then drops the scratch database):
```bat
call local.env.bat
deploy\local-demo\verify-seed.bat
```
Expected tail: `run1: 3 3 1 1 1 1`, `run2: 3 3 1 1 1 1` and `[4/4] PASS: seed-demo.sql is executable and repeatable on the real schema` (columns: demo users, info rows, appointments, records, versions, evidence rows). Requires `mysql`/`mysqldump` on PATH, `DB_PASSWORD` set, and a source database (default `meditrust`, pass another name as the first argument).

| role | username | password | email |
|---|---|---|---|
| patient | `demo_patient` | `DemoPatient@2026` | demo_patient@example.invalid |
| doctor  | `demo_doctor`  | `DemoDoctor@2026`  | demo_doctor@example.invalid |
| admin   | `demo_admin`   | `DemoAdmin@2026`   | demo_admin@example.invalid |

Seeded chain-ready demo: one EVIDENCED record (`id=900001`, version 1) with stored content hash, doctor signature and an evidence row. Its receipt marker `demo-local-seed-not-onchain` is a **local demo marker, not a real chain transaction**. The stored `content_hash` and `doctor_signature` are pinned constants: `DemoSeedSqlTest` re-derives the canonical JSON and sha256 from the snapshot and verifies the signature with the seeded public key, so the verify view must report hash/signature match for `900001`.

## 3) Start and health checks
Recommended: double-click repo-root `一键启动.bat`. After loading `local.env.bat` it runs `scripts\oneclick-preflight.ps1`, which checks all required env vars/keys, JDK, Node/npm, MySQL 3306, Redis 6379, FISCO node 20200, SDK certs (`ca.crt`/`sdk.crt`/`sdk.key`) and account key, backend jar, frontend `dist` and `node_modules`. If anything is missing it lists every missing item and exits 1 without starting anything. Only when the preflight passes does it start the backend jar on 8085 (`java -jar ruoyi-admin\target\ruoyi-admin.jar`) and the frontend preview on 5173 (`npm run preview`, serving the built `dist` with `/prod-api` proxied to 8085). Allow 1-3 minutes warmup.

Manual backend (from `HRIP_Backend_match`, env loaded): `java -jar ruoyi-admin\target\ruoyi-admin.jar`, or `mvn -pl ruoyi-admin spring-boot:run`.

| Check | Expected |
|---|---|
| Backend `http://localhost:8085` | log contains `MediTrust 启动自检通过`; login/captcha endpoint returns no 5xx |
| Frontend `http://localhost:5173` | login page loads and proxies API to 8085 |
| MySQL 3306 / Redis 6379 | reachable; login and token need both |
| FISCO 20200 | optional; absent node degrades evidence, not backend startup |

Two layers fail fast before the demo: (1) `scripts\oneclick-preflight.ps1` (one-click start only) checks env vars/keys, JDK, Node/npm, reachable MySQL/Redis/FISCO ports, SDK certs/account key and built artifacts, printing `[FAIL] One-click preflight found N missing item(s)` with the list and exiting 1; (2) at backend startup `MediTrustStartupSelfCheck` throws an `IllegalStateException` whose message starts `MediTrust 启动自检失败` and lists every missing required config. The self-check validates configuration presence, not live DB/chain connectivity or credential validity.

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
- Startup self-check verifies configuration presence, not live DB/chain connectivity; the one-click preflight also only probes TCP reachability and file existence, not credentials or contract validity.
- The record list is server-side role-scoped: `BlockServiceImpl.getMedicalRecordList` returns `selectByPatientSysUserId` for patients, own plus explicitly authorized records for doctors, and an empty list for other roles (admin uses the separate `/admin/*` metadata/audit/evidence endpoints); record detail additionally passes through `MedicalAccessPolicy.canViewMedicalRecord` and writes a `SENSITIVE_VIEW` / `ACCESS_DENIED` audit row. In a single-doctor/single-patient demo dataset both demo logins can legitimately see the same records because they are the two parties on them — expected, not a cross-tenant leak. The negative case (an unrelated second account seeing 0 records / 403) is covered by `T1AccessControlTest`, `MedicalAccessPolicyTest`, `MedicalActorResolverTest`, and `LoginIdContractTest`; the judge UI stays on the seeded demo accounts.
- Toolchain follow-ups: vue 3.5 + vue-tsc upgrade on its own branch; `e2e/README.md` still mentions the old main-project Vite version (the main app is now Vite 8) — docs-only staleness.
`upgrade_t16_evidence_reconcile.sql` (T08/#126, idempotent) adds nullable `medical_record_evidence.first_sent_at` and `retryable` for the background evidence reconciler: in-flight hashes stay in `pending_tx_hash` and are promoted to `tx_hash` only after chain readback confirmation; grace/backoff retries are bounded (default grace 60s, base backoff 60s doubling, cap 30min, max 3 auto retries) and revert receipts fail closed with no resend. Apply it before deploying code that writes or reads these columns; registered in `packaging/desktop/scripts/init-db.sh` and `apply-new-seeds.sh`. Rollback: `HRIP_Backend_match/sql/rollback_t16_evidence_reconcile.sql` (drops those two columns only; back up first; roll back code together).

Historical evidence precheck and three-pile health report (T09/#127): before deploying strict verification, run the read-only script `HRIP_Backend_match/sql/precheck_t17_duplicate_evidence.sql` (`mysql -u root -p meditrust < HRIP_Backend_match/sql/precheck_t17_duplicate_evidence.sql`) to list every `(record_id, version_no)` that has more than one row in `medical_record_evidence`, along with the duplicate rows' ids, anchor contract addresses and tx hashes. The script performs only `SELECT` queries and changes/deletes nothing. After upgrade, admins can open Admin Console → `历史体检` (`/admin/history-health`) to inspect the three mutually exclusive buckets over existing `EVIDENCED` rows — `HEALTHY`, `MISSING_RECEIPT_ONLY` and `ANCHOR_INVALID` — via read-only endpoints `GET /admin/evidenceHealth` and `POST /admin/evidenceHealth/backfillReceipt` (admin only). Backfilling a `MISSING_RECEIPT_ONLY` row scans `EvidenceStored` logs on that row's anchored contract (group + contract address + recordId + versionNo + evidenceKey verified), checks the original transaction receipt status and `to` address, and writes back the original `txHash` and `blockNumber` with an optimistic SQL guard — it never submits a new chain transaction. Event rescan caches only positive hits, never misses. Rows in `ANCHOR_INVALID` require the separate manual re-anchor tool (#130) and cannot be auto-backfilled here.
