@echo off
chcp 936 >nul
title Ruoyi-MediTrust OneClick Start

echo ==================================================
echo   Ruoyi-MediTrust Medical System One-Click Start
echo ==================================================
echo.

set "PROJ=D:\RUOYI_medical_trust\Ruoyi-MediTrust"

rem ------------------------------------------------------------------
rem Explicit JDK path (avoid broken Oracle javapath stub)
rem ------------------------------------------------------------------
set "JAVA_EXE=C:\Program Files\Java\jdk-11.0.2\bin\java.exe"
if not exist "%JAVA_EXE%" (
  echo [ERROR] JDK not found: %JAVA_EXE%
  echo         Fix JAVA_EXE at top of this script.
  pause
  exit /b 1
)

rem Load local secrets/config (DB_PASSWORD/JWT_SECRET/FISCO_EVIDENCE_ADDRESS/MEDITRUST_SIGN_MASTER_KEY etc.)
if exist "%~dp0local.env.bat" (
  call "%~dp0local.env.bat"
) else (
  echo [ERROR] local.env.bat not found.
  echo         Copy local.env.bat.example to local.env.bat and fill values.
  pause
  exit /b 1
)

if "%FISCO_EVIDENCE_ADDRESS%"=="" (
  echo [WARN] FISCO_EVIDENCE_ADDRESS is empty. T3 evidence on-chain will fail until configured.
)
if "%MEDITRUST_SIGN_MASTER_KEY%"=="" (
  echo [WARN] MEDITRUST_SIGN_MASTER_KEY is empty. T3 doctor signing will fail until configured.
)

rem ---- MySQL ----
netstat -ano | findstr ":3306" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (echo [OK] MySQL running) else (echo [WARN] MySQL not listening on 3306. Start MySQL80 service first.)

rem ---- Redis ----
rem NOTE: keep this section free of nested ( ) blocks and of ( ) inside echo.
rem An unescaped ")" in echo closes the enclosing block early and cmd aborts
rem the whole batch with "else was unexpected at this time".
netstat -ano | findstr ":6379" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 goto REDIS_RUNNING

rem Prefer the per-user logon scheduled task: a plain "start" dies with this window.
schtasks /run /tn RedisMediTrust >nul 2>&1
timeout /t 3 /nobreak >nul
netstat -ano | findstr ":6379" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 goto REDIS_TASK_STARTED

if exist "C:\Users\ZHENG\redis-win\redis-server.exe" goto REDIS_START_USER
if exist "D:\tools\redis\redis-server.exe" goto REDIS_START_TOOLS
echo [WARN] Redis not running and redis-server.exe not found. Install/start Redis on 6379.
goto REDIS_DONE

:REDIS_RUNNING
echo [OK] Redis running
goto REDIS_DONE

:REDIS_TASK_STARTED
echo [START] Redis - scheduled task RedisMediTrust
goto REDIS_DONE

:REDIS_START_USER
start "Redis" "C:\Users\ZHENG\redis-win\redis-server.exe"
echo [START] Redis - C:\Users\ZHENG\redis-win
goto REDIS_DONE

:REDIS_START_TOOLS
start "Redis" "D:\tools\redis\redis-server.exe"
echo [START] Redis - D:\tools\redis

:REDIS_DONE

rem ---- FISCO (WSL node) ----
netstat -ano | findstr ":20200" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 goto FISCO_OK
powershell -NoProfile -Command "if (Test-NetConnection -ComputerName 127.0.0.1 -Port 20200 -WarningAction SilentlyContinue -InformationLevel Quiet) { exit 0 } else { exit 1 }" >nul 2>&1
if %errorlevel% equ 0 goto FISCO_OK
goto FISCO_START

:FISCO_OK
echo [OK] FISCO node running
goto FISCO_DONE

:FISCO_START
where wsl >nul 2>&1
if %errorlevel% neq 0 (
  echo [WARN] WSL not found. Start FISCO node manually - port 20200.
  goto FISCO_DONE
)
start "FISCO Node" wsl -d Ubuntu -e bash -c "cd ~/fisco/home/zheng/fisco/nodes/127.0.0.1 && (ss -ltnp | grep -q 20200 || bash start_all.sh)"
echo [START] FISCO node (WSL), waiting...
timeout /t 10 /nobreak >nul

:FISCO_DONE

rem ---- Backend ----
netstat -ano | findstr ":8085" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] Backend running
) else (
  start "Backend-SpringBoot" /D "D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match" cmd /k "call "%PROJ%\local.env.bat" && "%JAVA_EXE%" -jar ruoyi-admin\target\ruoyi-admin.jar"
  echo [START] Backend Spring Boot - env from local.env.bat
)

rem ---- Frontend ----
netstat -ano | findstr ":5173" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] Frontend running
) else (
  start "Frontend-Vite" /D "D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts" cmd /k "set NODE_OPTIONS=--use-system-ca && npm run dev"
  echo [START] Frontend Vite
)

echo.
echo Services starting. Allow 1-3 minutes for backend warmup.
echo URL: http://localhost:5173
echo Stop: close the opened windows.
echo.
pause
