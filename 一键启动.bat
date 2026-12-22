@echo off
chcp 936 >nul
title Ruoyi-MediTrust OneClick Start

echo ==================================================
echo   Ruoyi-MediTrust Medical System One-Click Start
echo ==================================================
echo.

rem ------------------------------------------------------------------
rem Resolve the repo root from this script's own location (no hardcoded paths).
rem ------------------------------------------------------------------
set "PROJ=%~dp0"
if "%PROJ:~-1%"=="\" set "PROJ=%PROJ:~0,-1%"

rem Load local secrets/config (DB_PASSWORD/JWT_SECRET/FISCO_EVIDENCE_ADDRESS/MEDITRUST_SIGN_MASTER_KEY etc.)
rem local.env.bat is gitignored; the preflight below reports it when missing.
if exist "%PROJ%\local.env.bat" call "%PROJ%\local.env.bat"

rem ------------------------------------------------------------------
rem Resolve the JDK: JAVA_HOME first, then java on PATH.
rem ------------------------------------------------------------------
set "JAVA_EXE="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not defined JAVA_EXE for /f "delims=" %%J in ('where java.exe 2^>nul') do if not defined JAVA_EXE set "JAVA_EXE=%%J"

rem ------------------------------------------------------------------
rem Fail-fast preflight: checks JDK, Node/npm, MySQL, Redis, FISCO node (warn only),
rem SDK certificates/account key, required env vars and build artifacts.
rem Any missing required item is listed and nothing is started.
rem ------------------------------------------------------------------
powershell -NoProfile -ExecutionPolicy Bypass -File "%PROJ%\scripts\oneclick-preflight.ps1" -RepoRoot "%PROJ%"
if not errorlevel 1 goto PREFLIGHT_OK
echo.
echo [FAIL] Startup aborted by the preflight check. Nothing was started.
pause
exit /b 1
:PREFLIGHT_OK

rem ---- Backend ----
set "BACKEND_STARTED="
netstat -ano | findstr ":8085" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] Backend already running on 8085
) else (
  start "Backend-SpringBoot" /D "%PROJ%\HRIP_Backend_match" cmd /k "call "%PROJ%\local.env.bat" && "%JAVA_EXE%" -jar ruoyi-admin\target\ruoyi-admin.jar"
  echo [START] Backend Spring Boot - env from local.env.bat
  set "BACKEND_STARTED=1"
)

rem ---- Wait for backend readiness: vite proxy returns 502 while 8085 is still booting ----
rem ---- Spring Boot warmup is ~15s; without this the frontend opens first and every early API call 502s ----
if not defined BACKEND_STARTED goto BACKEND_READY_DONE
echo [WAIT] Waiting for backend on 8085 (Spring Boot warmup, usually ~15s)...
powershell -NoProfile -Command "$ok=$false; for($i=0;$i -lt 90;$i++){ try { $r=Invoke-WebRequest -Uri 'http://127.0.0.1:8085/captchaImage' -UseBasicParsing -TimeoutSec 2; if($r.StatusCode -eq 200){$ok=$true;break} } catch {}; Start-Sleep -Milliseconds 1000 }; if($ok){Write-Host '[OK] Backend is ready on 8085'; exit 0} else {Write-Host '[WARN] Backend not ready after 90s - check the Backend-SpringBoot window'; exit 2}"
:BACKEND_READY_DONE

rem ---- Frontend (built dist served by vite preview; /prod-api proxied to 8085) ----
netstat -ano | findstr ":5173" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] Frontend already running on 5173
) else (
  start "Frontend-Preview" /D "%PROJ%\ruoyi-web-vue3-ts" cmd /k "npm run preview"
  echo [START] Frontend preview
)

echo.
echo Services starting. Allow 1-3 minutes for backend warmup.
echo URL: http://localhost:5173
echo Stop: close the opened windows.
echo.
pause
