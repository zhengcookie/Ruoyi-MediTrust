@echo off
chcp 936 >nul
title Backend-SpringBoot

rem Use a prebuilt jar; this script does not compile anything.
rem Credentials and secrets come from local.env.bat (git-ignored).

cd /d "%~dp0HRIP_Backend_match"

if exist "%~dp0local.env.bat" (
  call "%~dp0local.env.bat"
) else (
  echo [ERROR] local.env.bat not found. Copy local.env.bat.example and fill values.
  pause
  exit /b 1
)

set "JAVA_EXE=C:\Program Files\Java\jdk-11.0.2\bin\java.exe"
if not exist "%JAVA_EXE%" (
  echo [ERROR] JDK not found: %JAVA_EXE%
  pause
  exit /b 1
)

if not exist "ruoyi-admin\target\ruoyi-admin.jar" (
  echo [ERROR] ruoyi-admin\target\ruoyi-admin.jar not found.
  echo         Build it first: mvn -DskipTests package  ^(or run in IDEA^)
  pause
  exit /b 1
)

rem MySQL / Redis / FISCO must already be running (see one-click start script).
echo [INFO] Starting backend on http://localhost:8085 ...
"%JAVA_EXE%" -jar ruoyi-admin\target\ruoyi-admin.jar

echo.
echo [EXIT] Backend exited with code %errorlevel%.
echo        Scroll up for the real error. Window stays open.
pause
