@echo off
chcp 936 >nul
title Ruoyi-MediTrust 一键启动

echo ==================================================
echo   Ruoyi-MediTrust 医疗系统 一键启动
echo ==================================================
echo.

set "PROJ=D:\RUOYI_medical_trust\Ruoyi-MediTrust"

rem ------------------------------------------------------------------
rem 显式指定 JDK。
rem PATH 上的 C:\Program Files\Common Files\Oracle\Java\javapath\java.exe
rem 是一个已损坏的启动器存根（执行即 0xC0000409 崩溃，无任何输出），
rem 因此本脚本绝不能直接写 java，必须用绝对路径。
rem ------------------------------------------------------------------
set "JAVA_EXE=C:\Program Files\Java\jdk-11.0.2\bin\java.exe"
if not exist "%JAVA_EXE%" (
  echo [错误] 未找到 JDK: %JAVA_EXE%
  echo         请修改本脚本开头的 JAVA_EXE 路径。
  pause
  exit /b 1
)

rem 加载本机环境变量（含数据库密码/JWT密钥，该文件不入库）
if exist "%~dp0local.env.bat" (
  call "%~dp0local.env.bat"
) else (
  echo [错误] 未找到 local.env.bat
  echo         请复制 local.env.bat.example 为 local.env.bat 并填入凭据。
  pause
  exit /b 1
)


netstat -ano | findstr ":3306" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (echo [OK] MySQL 已运行) else (echo [提示] MySQL 未运行，请到 Windows 服务中启动 MySQL80)

netstat -ano | findstr ":6379" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] Redis 已运行
) else (
  start "Redis" "C:\Users\ZHENG\redis-win\redis-server.exe"
  echo [启动] Redis
)

rem ------------------------------------------------------------------
rem FISCO 检测：WSL2 的 localhost 转发不会在 Windows 侧显示 LISTENING
rem 套接字，所以只靠 netstat 会误判成没启动。这里先试 netstat，
rem 再用 PowerShell 做一次真实 TCP 探测兜底。
rem 用 goto 而不是 if 块内 set，避免变量延迟展开的坑。
rem ------------------------------------------------------------------
netstat -ano | findstr ":20200" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 goto FISCO_OK
powershell -NoProfile -Command "if (Test-NetConnection -ComputerName 127.0.0.1 -Port 20200 -WarningAction SilentlyContinue -InformationLevel Quiet) { exit 0 } else { exit 1 }" >nul 2>&1
if %errorlevel% equ 0 goto FISCO_OK
goto FISCO_START

:FISCO_OK
echo [OK] FISCO 节点已运行
goto FISCO_DONE

:FISCO_START
start "FISCO节点" wsl -d Ubuntu -e bash -c "cd ~/fisco/home/zheng/fisco/nodes/127.0.0.1/node0 && bash start.sh"
echo [启动] FISCO 节点，等待就绪...
timeout /t 10 /nobreak >nul

:FISCO_DONE

netstat -ano | findstr ":8085" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] 后端已运行
) else (
  start "后端SpringBoot" /D "D:\RUOYI_medical_trust\Ruoyi-MediTrust\HRIP_Backend_match" cmd /k ""%JAVA_EXE%" -jar ruoyi-admin\target\ruoyi-admin.jar"
  echo [启动] 后端 Spring Boot
)

netstat -ano | findstr ":5173" | findstr "LISTENING" >nul 2>&1
if %errorlevel% equ 0 (
  echo [OK] 前端已运行
) else (
  start "前端Vite" /D "D:\RUOYI_medical_trust\Ruoyi-MediTrust\ruoyi-web-vue3-ts" cmd /k "set NODE_OPTIONS=--use-system-ca && npm run dev"
  echo [启动] 前端 Vite
)

echo.
echo 服务已在新窗口启动。后端约需 1-3 分钟完成初始化（JVM + Spring 启动 + 连接链），请耐心等待。
echo 访问地址: http://localhost:5173
echo 停止服务: 关闭对应窗口即可
echo.
pause