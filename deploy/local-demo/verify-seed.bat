@echo off
rem #105: verify deploy/local-demo/seed-demo.sql against a scratch copy of the real schema.
rem Usage: verify-seed.bat [source-db]   (default: meditrust; DB_PASSWORD must be set)
rem It copies the schema into <source-db>_seedcheck, runs the seed twice, and asserts both runs
rem produce the same known state, then drops the scratch database.
setlocal enabledelayedexpansion
set "SRC=%~1"
if "%SRC%"=="" set "SRC=meditrust"
set "CHECK=%SRC%_seedcheck"
set "ROOT=%~dp0..\.."

if "%DB_PASSWORD%"=="" (
  echo [FAIL] DB_PASSWORD is not set. Run "call local.env.bat" first. 1>&2
  exit /b 1
)
where mysql >nul 2>nul || ( echo [FAIL] mysql client not on PATH 1>&2 & exit /b 1 )
where mysqldump >nul 2>nul || ( echo [FAIL] mysqldump not on PATH 1>&2 & exit /b 1 )

echo [1/4] recreating scratch database %CHECK% from %SRC% schema
mysql -uroot -p%DB_PASSWORD% -e "DROP DATABASE IF EXISTS %CHECK%; CREATE DATABASE %CHECK% DEFAULT CHARACTER SET utf8mb4;" || exit /b 1
mysqldump --no-data --skip-add-drop-table --no-tablespaces -uroot -p%DB_PASSWORD% %SRC% | mysql -uroot -p%DB_PASSWORD% %CHECK% || ( echo [FAIL] schema copy failed 1>&2 & exit /b 1 )

echo [2/4] running seed-demo.sql (twice, must be idempotent)
for %%N in (1 2) do (
  mysql --default-character-set=utf8mb4 -uroot -p%DB_PASSWORD% -D %CHECK% < "%ROOT%\deploy\local-demo\seed-demo.sql" || ( echo [FAIL] seed run %%N failed 1>&2 & exit /b 1 )
  mysql -uroot -p%DB_PASSWORD% -N -B -D %CHECK% -e "SELECT (SELECT COUNT(*) FROM sys_user WHERE user_id IN (900001,900002,900003)), (SELECT COUNT(*) FROM info WHERE id IN (900001,900002,900003)), (SELECT COUNT(*) FROM appointments WHERE id=900001), (SELECT COUNT(*) FROM medical_record WHERE id=900001), (SELECT COUNT(*) FROM medical_record_version WHERE record_id=900001), (SELECT COUNT(*) FROM medical_record_evidence WHERE record_id=900001);" > "%TEMP%\seedcheck_run%%N.txt" || ( echo [FAIL] counting after run %%N failed 1>&2 & exit /b 1 )
)

set "EXPECTED=3	3	1	1	1	1"
set "RUN1="
set /p RUN1=<"%TEMP%\seedcheck_run1.txt"
set "RUN2="
set /p RUN2=<"%TEMP%\seedcheck_run2.txt"
echo run1: %RUN1%
echo run2: %RUN2%
if not "%RUN1%"=="%RUN2%" ( echo [FAIL] repeated seed runs are not idempotent 1>&2 & goto :cleanup_fail )
set "EXPECTED=3	3	1	1	1	1"
if not "%RUN1%"=="%EXPECTED%" ( echo [FAIL] unexpected demo state: expected users=3 info=3 appointment=1 record=1 version=1 evidence=1 1>&2 & goto :cleanup_fail )

echo [3/4] dropping scratch database
mysql -uroot -p%DB_PASSWORD% -e "DROP DATABASE IF EXISTS %CHECK%;"
del "%TEMP%\seedcheck_run1.txt" "%TEMP%\seedcheck_run2.txt" >nul 2>nul
echo [4/4] PASS: seed-demo.sql is executable and repeatable on the real schema
exit /b 0

:cleanup_fail
mysql -uroot -p%DB_PASSWORD% -e "DROP DATABASE IF EXISTS %CHECK%;"
del "%TEMP%\seedcheck_run1.txt" "%TEMP%\seedcheck_run2.txt" >nul 2>nul
exit /b 1
