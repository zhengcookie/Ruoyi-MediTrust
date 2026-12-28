@echo off
rem ==========================================================
rem MediTrust LOCAL DEMO env (fictional demo only).
rem Copy to repo-root local.env.bat (gitignored), which 一键启动.bat calls.
rem No real SMTP, no external mail. Verification codes are exposed to the
rem caller ONLY when local-demo + expose switch are both enabled.
rem ==========================================================

rem --- DB ---
rem DB_PASSWORD is required: the real local MySQL (root) password.
set DB_PASSWORD=CHANGE_ME
rem Optional URL/username overrides. application-druid.yml already defaults to
rem localhost:3306/meditrust + root, so these are only needed for a non-default DB.
rem useSSL=false is friendlier for a local no-cert MySQL 8. In a .bat file %%2B is a literal '+'.
set DB_URL=jdbc:mysql://localhost:3306/meditrust?useUnicode=true&characterEncoding=utf8&zeroDateTimeBehavior=convertToNull&useSSL=false&serverTimezone=GMT%%2B8
set DB_USERNAME=root
rem Druid monitor console login-password (login-username is root in application-druid.yml; /druid).
set DRUID_PASSWORD=demo-druid

rem --- app secrets (required) ---
set JWT_SECRET=local-demo-jwt-secret-change-me-32bytes-min
rem Sign master key (32 raw chars). The demo seed (seed-demo.sql) wraps the doctor private key
rem with this exact value, so it MUST stay MediTrustDemoMasterKey_2026_32B! for seeded sign/verify.
set MEDITRUST_SIGN_MASTER_KEY=MediTrustDemoMasterKey_2026_32B!
rem Record field-encryption master key (AES-256-GCM, ENC:v1 medical_record / version snapshot fields).
rem Required non-empty by the startup self-check; accepts 64 hex / 32 raw chars / 32-byte base64.
rem Demo-only fake 64-hex value. Keep it STABLE for a given demo DB and back it up separately from
rem the database (losing it makes ENC:v1 fields undecryptable). Fresh seed-demo.sql is plaintext and
rem is encrypted by the startup migration, so a freshly re-seeded demo DB works with this value.
rem Rotation / backup: docs/key-management-runbook.md and docs/record-encryption-migration.md.
set MEDITRUST_RECORD_KEY=a1b2c3d4e5f60718a1b2c3d4e5f60718a1b2c3d4e5f60718a1b2c3d4e5f60718

rem --- local demo switches (all three explicit) ---
set MEDITRUST_LOCAL_DEMO=true
rem Return verificationCode in the /sendCode response for offline UI completion (local-demo only;
rem fail-closed: the startup self-check rejects expose=true when local-demo is off).
set MEDITRUST_EXPOSE_VERIFICATION_CODE=true
set MEDITRUST_STARTUP_FAIL_FAST=true

rem --- mail (NOT used in local-demo) ---
rem In local-demo VerificationMailService returns before any SMTP send. For a real (non-local-demo)
rem deployment, MEDITRUST_LOCAL_DEMO=false requires MAIL_USERNAME + MAIL_PASSWORD and the expose
rem switch must stay false, otherwise startup fails fast.
set MAIL_HOST=smtp.qq.com
set MAIL_PORT=465
set MAIL_USERNAME=
set MAIL_PASSWORD=

rem --- FISCO-BCOS ---
rem FISCO_EVIDENCE_ADDRESS is required (non-empty) by the startup self-check even when the chain node
rem is offline. The zero address below is an offline placeholder: the backend still starts, but
rem on-chain evidence store/verify degrade to available=false / local receipt markers (no 500).
rem For a real on-chain demo set the deployed evidence contract address and run a reachable FISCO
rem node with the matching certs. (#87 retired the old MedicalPlatform/asset contract; evidence only.)
set FISCO_EVIDENCE_ADDRESS=0x0000000000000000000000000000000000000000
rem Optional node/cert overrides; defaults match the one-click local single-node setup.
rem Credentials stay in the gitignored HRIP_Backend_match/secrets directory (or another env-pointed external path), never in src/main/resources.
rem set FISCO_NODES=127.0.0.1:20200
rem set FISCO_CERT_PATH=secrets/fisco/conf
rem Account: a MEDITRUST encrypted PEM for the new hot account (not a plaintext SDK PEM). There is
rem no default account file/password; the preflight requires both FISCO_ACCOUNT_FILE_PATH and
rem FISCO_ACCOUNT_PASSWORD (non-empty, not CHANGE_ME). See docs/v2-governance-runbook.md.
rem set FISCO_ACCOUNT_FILE_PATH=/absolute/path/to/hot-account.pem
rem set FISCO_ACCOUNT_PASSWORD=
rem set FISCO_GROUP_ID=1
