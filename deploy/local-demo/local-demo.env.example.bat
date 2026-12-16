@echo off
rem ==========================================================
rem MediTrust LOCAL DEMO env (fictional demo only).
rem Copy to local.env.bat (gitignored) or run this script directly after editing DB password.
rem No real SMTP, no external mail. Verification codes are exposed to caller ONLY in local-demo.
rem ==========================================================

rem --- DB (required) ---
set DB_PASSWORD=CHANGE_ME
set DB_URL=jdbc:mysql://localhost:3306/meditrust?useUnicode=true&characterEncoding=utf8&zeroDateTimeBehavior=convertToNull&useSSL=false&serverTimezone=GMT%%2B8
set DB_USERNAME=root
set DRUID_PASSWORD=demo-druid

rem --- app secrets (required) ---
set JWT_SECRET=local-demo-jwt-secret-change-me-32bytes-min
rem 32-byte master key (base64 or 32 raw chars). Demo seed uses this exact value.
set MEDITRUST_SIGN_MASTER_KEY=MediTrustDemoMasterKey_2026_32B!
rem record key placeholder for startup self-check (no runtime field encryption in current code path)
set MEDITRUST_RECORD_KEY=local-demo-record-key-change-me

rem --- local demo switches ---
set MEDITRUST_LOCAL_DEMO=true
rem explicit opt-in: return verificationCode in /sendCode response (local-demo only)
set MEDITRUST_EXPOSE_VERIFICATION_CODE=true
set MEDITRUST_STARTUP_FAIL_FAST=true

rem --- mail (NOT required in local-demo) ---
set MAIL_HOST=smtp.qq.com
set MAIL_PORT=465
set MAIL_USERNAME=
set MAIL_PASSWORD=

rem --- FISCO-BCOS (required for startup self-check) ---
rem set FISCO_NODES=127.0.0.1:20200
rem set FISCO_CERT_PATH=conf
rem set FISCO_MEDICAL_CONTRACT=0x...
rem set FISCO_EVIDENCE_CONTRACT=0x...
