param(
    [string]$EnvFile = (Join-Path $PSScriptRoot '..\.env'),
    [string]$SeedSql = (Join-Path $PSScriptRoot '..\seed-online-demo.sql'),
    [string]$MysqlExe = $env:MYSQL_EXE,
    [switch]$Yes
)
# MediTrust online-demo DB reset (issue #92).
# Replaces ALL rows in the online demo database with the fixed seed (3 demo accounts, 1 record in COMPLETED state).
# Chain data is NOT touched: old on-chain evidence transactions remain on the chain.
# The database name must contain 'demo' (refuses anything that looks like a production DB).
$ErrorActionPreference = 'Stop'
function Fail([string]$msg) { Write-Host ('[reset][ERROR] ' + $msg) -ForegroundColor Red; exit 1 }
function Info([string]$msg) { Write-Host ('[reset] ' + $msg) }
if (-not (Test-Path $EnvFile)) { Fail ('env file not found: ' + $EnvFile) }
if (-not (Test-Path $SeedSql)) { Fail ('seed sql not found: ' + $SeedSql) }
$envMap = @{}
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    if ($line -match '^\s*set\s+"([A-Za-z_][A-Za-z0-9_]*)=(.*)"\s*$') { $envMap[$Matches[1]] = $Matches[2] }
}
foreach ($k in @('DB_URL','DB_USERNAME','DB_PASSWORD')) { if (-not $envMap.ContainsKey($k) -or -not $envMap[$k]) { Fail ('env var missing in env file: ' + $k) } }
if ($envMap['DB_URL'] -notmatch '^jdbc:mysql://([^/:?]+)(?::(\d+))?/([^?]+)') { Fail 'cannot parse DB_URL (expected jdbc:mysql://host:port/dbname?...)'; }
$dbHost = $Matches[1]; $dbPort = if ($Matches[2]) { $Matches[2] } else { '3306' }; $dbName = $Matches[3]
if ($dbName -notmatch 'demo') { Fail ('refusing to reset database without demo in its name: ' + $dbName) }
if (-not $MysqlExe) { $c = Get-Command mysql -ErrorAction SilentlyContinue; if ($c) { $MysqlExe = $c.Source } }
if (-not $MysqlExe -or -not (Test-Path $MysqlExe)) { Fail 'mysql.exe not found; pass -MysqlExe <path to mysql.exe> or set MYSQL_EXE' }
$mysqlExe = (Resolve-Path $MysqlExe).Path

Info ('target database: ' + $dbName + ' on ' + $dbHost + ':' + $dbPort + ' (user ' + $envMap['DB_USERNAME'] + ')')
Info 'this wipes all online-demo rows and re-inserts the fixed seed. Chain data is NOT touched (old transactions remain on-chain).'
if (-not $Yes) {
    $ans = Read-Host 'Type RESET to continue'
    if ($ans -ne 'RESET') { Info 'aborted'; exit 1 }
}
# Use a tiny temporary .bat so %DB_PASSWORD% is expanded AFTER the env file has been called
# (variables in one cmd line would be expanded before 'call env' runs). The bat lives in .runtime and is deleted after use.
$runtime = Join-Path $PSScriptRoot '..\.runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
$bat = Join-Path $runtime 'reset-online-demo.tmp.bat'
$lines = @(
    '@echo off',
    ('call "' + $EnvFile + '"'),
    'set "MYSQL_PWD=%DB_PASSWORD%"',
    ('"' + $mysqlExe + '" --host=' + $dbHost + ' --port=' + $dbPort + ' --user=%DB_USERNAME% --default-character-set=utf8mb4 --database=' + $dbName + ' --table < "' + $SeedSql + '"'),
    'set "MYSQL_PWD="'
)
Set-Content -LiteralPath $bat -Value $lines -Encoding ASCII
try { & cmd.exe /c ('"' + $bat + '"') } finally { Remove-Item -Force $bat -ErrorAction SilentlyContinue }
if ($LASTEXITCODE -ne 0) { Fail ('seed SQL failed with exit code ' + $LASTEXITCODE) }
Info 'seed reset done. Demo accounts: demo_patient / demo_doctor / demo_admin (passwords per RUNBOOK); record 900001 is back to COMPLETED with local marker evidence (shown as PENDING, never as real).'
