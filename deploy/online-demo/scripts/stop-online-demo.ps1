param(
    [switch]$IncludeChain,
    [string]$WslDistro = 'Ubuntu',
    [string]$ChainDir = '$HOME/meditrust-demo-chain'
)
# MediTrust online-demo stop (issue #92).
# Stops: tunnel(s) recorded in .runtime, nginx entry, backend. Does NOT stop MySQL/Redis (host services).
# Does NOT reset the DB and does NOT delete chain data.
$ErrorActionPreference = 'Continue'
$runtime = Join-Path $PSScriptRoot '..\.runtime'
function Info([string]$msg) { Write-Host ('[stop] ' + $msg) }
if (-not (Test-Path $runtime)) { Info 'no runtime directory; nothing recorded as running'; exit 0 }
$runtime = (Resolve-Path $runtime).Path

# --- tunnel(s) ---
foreach ($name in @('cpolar','natapp')) {
    $pf = Join-Path $runtime ($name + '.pid')
    if (Test-Path $pf) {
        $tpid = (Get-Content $pf | Select-Object -First 1)
        if ($tpid -and (Get-Process -Id $tpid -ErrorAction SilentlyContinue)) {
            & taskkill.exe /PID $tpid /T /F | Out-Null
            Info ('stopped ' + $name + ' tunnel pid ' + $tpid + ' (public URL no longer served)')
        } else { Info ($name + ' tunnel pid ' + $tpid + ' not running') }
        Remove-Item -Force $pf -ErrorAction SilentlyContinue
    }
}

# --- nginx ---
$npf = Join-Path $runtime 'nginx.pid'
$prefixFile = Join-Path $runtime 'nginx.prefix.txt'
$confFile = Join-Path $runtime 'nginx.conf.txt'
if ((Test-Path $npf) -and (Test-Path $prefixFile)) {
    $npid = (Get-Content $npf | Select-Object -First 1)
    $prefix = (Get-Content $prefixFile | Select-Object -First 1)
    $nexe = Join-Path $prefix 'nginx.exe'
    if ($npid -and (Get-Process -Id $npid -ErrorAction SilentlyContinue)) {
        if ((Test-Path $nexe) -and (Test-Path $confFile)) {
            & $nexe -s quit -p $prefix -c (Get-Content $confFile | Select-Object -First 1) 2>&1 | Out-Null
            Start-Sleep -Seconds 2
        }
        if (Get-Process -Id $npid -ErrorAction SilentlyContinue) { & taskkill.exe /PID $npid /T /F | Out-Null; Start-Sleep -Seconds 1 }
        Info ('stopped nginx entry pid ' + $npid + ' (127.0.0.1:8088 closed)')
    } else { Info 'nginx pid not running' }
    Remove-Item -Force $npf -ErrorAction SilentlyContinue
} else { Info 'no nginx pid recorded' }

# --- backend ---
$bpf = Join-Path $runtime 'backend.pid'
if (Test-Path $bpf) {
    $bpid = (Get-Content $bpf | Select-Object -First 1)
    if ($bpid -and (Get-Process -Id $bpid -ErrorAction SilentlyContinue)) {
        & taskkill.exe /PID $bpid /T /F | Out-Null
        Info ('stopped backend process tree pid ' + $bpid + ' (8085 closed)')
    } else { Info ('backend pid ' + $bpid + ' not running') }
    Remove-Item -Force $bpf -ErrorAction SilentlyContinue
} else { Info 'no backend pid recorded' }

if ($IncludeChain) {
    $remote = 'cd "' + $ChainDir + '/nodes/127.0.0.1" && bash stop_all.sh'
    & wsl.exe -d $WslDistro bash -lc $remote 2>&1 | Select-Object -Last 3 | ForEach-Object { Info $_ }
    Info 'FISCO demo chain stop requested (-IncludeChain); chain data on disk is untouched'
} else { Info 'FISCO chain left running (pass -IncludeChain to stop it; chain data is never deleted)' }
Info 'MySQL/Redis left running. Public access ends when the tunnel process is stopped.'
