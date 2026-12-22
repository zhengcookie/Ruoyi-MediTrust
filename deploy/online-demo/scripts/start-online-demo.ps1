param(
    [string]$EnvFile = (Join-Path $PSScriptRoot '..\.env'),
    [string]$NginxExe = $env:NGINX_EXE,
    [string]$BackendJar = (Join-Path $PSScriptRoot '..\..\..\HRIP_Backend_match\ruoyi-admin\target\ruoyi-admin.jar'),
    [int]$EntryPort = 8088,
    [string]$WslDistro = 'Ubuntu',
    [string]$ChainDir = '$HOME/meditrust-demo-chain',
    [switch]$SkipChain,
    [switch]$SkipBackend,
    [switch]$SkipNginx,
    [switch]$SkipTunnel,
    [ValidateSet('cpolar','natapp')]
    [string]$TunnelProvider = 'cpolar',
    [string]$CpolarExe = $env:CPOLAR_EXE,
    [string]$NatappExe = $env:NATAPP_EXE,
    [string]$CpolarHome = $env:CPOLAR_HOME,
    [string]$NatappConfig = $env:NATAPP_CONFIG,
    [int]$TunnelTimeoutSeconds = 45,
    [switch]$AllowInsecureHttpLabOnly,
    [switch]$Force
)
# MediTrust online-demo local start (issue #92).
# Starts: WSL FISCO chain (best effort), Spring Boot backend (8085), Nginx entry (127.0.0.1:8088),
# then opens the public tunnel (cpolar HTTPS by default) and prints the public URL.
# Does NOT start MySQL/Redis (host services; see RUNBOOK prerequisites).
# -SkipTunnel only rehearses the local stack (no public URL). -TunnelProvider natapp is HTTP-only
# for Free and is refused unless the explicit -AllowInsecureHttpLabOnly lab diagnostic opt-in is used.
# Secrets stay in the local env file; this script never prints values from it.
$ErrorActionPreference = 'Stop'
$runtime = Join-Path $PSScriptRoot '..\.runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
$runtime = (Resolve-Path $runtime).Path
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$nl = [string][char]10

function Fail([string]$msg) { Write-Host ('[start][ERROR] ' + $msg) -ForegroundColor Red; exit 1 }
function Info([string]$msg) { Write-Host ('[start] ' + $msg) }
function Fwd([string]$p) { return ($p -replace '\\','/') }

if (-not (Test-Path $EnvFile)) { Fail ('env file not found: ' + $EnvFile + ' (copy deploy/online-demo/env/online-demo.env.example and fill locally; never commit)') }
if (-not (Test-Path $BackendJar)) { Fail ('backend jar not found: ' + $BackendJar + ' (build: mvn -o -q -pl ruoyi-admin -am -DskipTests clean package)') }

# --- parse env lines without echoing values ---
$envMap = @{}
foreach ($line in Get-Content -LiteralPath $EnvFile) {
    if ($line -match '^\s*set\s+"([A-Za-z_][A-Za-z0-9_]*)=(.*)"\s*$') { $envMap[$Matches[1]] = $Matches[2] }
}
$serverPort = if ($envMap.ContainsKey('SERVER_PORT')) { [int]$envMap['SERVER_PORT'] } else { 8085 }

# --- 1) chain (best effort; backend can start with chain down by design) ---
if (-not $SkipChain) {
    $rpcOk = $false
    try {
        $resp = Invoke-RestMethod -Uri 'http://127.0.0.1:8555' -Method Post -ContentType 'application/json' -Body '{"jsonrpc":"2.0","method":"getBlockNumber","params":[1],"id":1}' -TimeoutSec 3
        if ($null -ne $resp.result) { $rpcOk = $true; Info ('FISCO RPC already up, blockNumber=' + $resp.result) }
    } catch { }
    if (-not $rpcOk) {
        Info ('starting WSL FISCO demo chain (' + $WslDistro + ' ' + $ChainDir + ') ...')
        $remote = 'cd "' + $ChainDir + '/nodes/127.0.0.1" && bash start_all.sh'
        & wsl.exe -d $WslDistro bash -lc $remote 2>&1 | Select-Object -Last 4 | ForEach-Object { Info $_ }
        for ($i = 0; $i -lt 20; $i++) {
            Start-Sleep -Seconds 1
            try {
                $resp = Invoke-RestMethod -Uri 'http://127.0.0.1:8555' -Method Post -ContentType 'application/json' -Body '{"jsonrpc":"2.0","method":"getBlockNumber","params":[1],"id":1}' -TimeoutSec 3
                if ($null -ne $resp.result) { $rpcOk = $true; Info ('FISCO RPC up, blockNumber=' + $resp.result); break }
            } catch { }
        }
        if (-not $rpcOk) { Info 'WARN: chain RPC not reachable; continuing in degraded mode (evidence/verify will report unavailable)' }
    }
}

# --- 2) backend ---
if (-not $SkipBackend) {
    $pidFile = Join-Path $runtime 'backend.pid'
    if (Test-Path $pidFile) {
        $oldPid = (Get-Content $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
        if ($oldPid -and (Get-Process -Id $oldPid -ErrorAction SilentlyContinue)) {
            if ($Force) { & taskkill.exe /PID $oldPid /T /F | Out-Null; Start-Sleep -Seconds 2 }
            else { Fail ('backend already running (pid ' + $oldPid + '); use stop-online-demo.ps1 or -Force') }
        }
    }
    $javaExe = (Get-Command java -ErrorAction SilentlyContinue | Select-Object -First 1)
    if (-not $javaExe) { Fail 'java not found on PATH; install JDK 11+ and ensure java.exe is on PATH' }
    $log = Join-Path $runtime 'backend.log'
    $errLog = Join-Path $runtime 'backend.err.log'
    # The env file is a cmd-style `set "K=V"` file (default name `.env`), which cmd.exe `call`
    # cannot execute. Pass the parsed values straight to the java child's environment instead;
    # values are only set in this process for the duration of Start-Process and then restored,
    # so secrets never reach argv, a temp batch file, or the log.
    $prevEnv = @{}
    foreach ($k in $envMap.Keys) {
        $prevEnv[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
        [Environment]::SetEnvironmentVariable($k, $envMap[$k], 'Process')
    }
    try {
        $proc = Start-Process -FilePath $javaExe.Source -ArgumentList ('-jar "' + $BackendJar + '"') -WorkingDirectory $repoRoot -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError $errLog -PassThru
    } finally {
        foreach ($k in $envMap.Keys) { [Environment]::SetEnvironmentVariable($k, $prevEnv[$k], 'Process') }
    }
    Set-Content -Path $pidFile -Value $proc.Id -Encoding ASCII
    Info ('backend starting (java pid ' + $proc.Id + ', port ' + $serverPort + ', log ' + $log + ', stderr ' + $errLog + ')')
    $up = $false
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Seconds 1
        try { $h = Invoke-WebRequest -Uri ('http://127.0.0.1:' + $serverPort + '/health') -UseBasicParsing -TimeoutSec 2; if ($h.StatusCode -eq 200) { $up = $true; break } } catch { }
    }
    if (-not $up) { Fail ('backend health check failed after 60s; inspect ' + $log + ' and ' + $errLog + ' (startup self-check lists missing env vars)') }
    Info ('backend healthy on 127.0.0.1:' + $serverPort)
}

# --- 3) nginx ---
if (-not $SkipNginx) {
    if (-not $NginxExe) {
        $cmd = Get-Command nginx -ErrorAction SilentlyContinue
        if ($cmd) { $NginxExe = $cmd.Source }
    }
    if (-not $NginxExe -or -not (Test-Path $NginxExe)) { Fail 'nginx.exe not found; pass -NginxExe <path to nginx.exe> or set NGINX_EXE' }
    $nginxExe = (Resolve-Path $NginxExe).Path
    $nginxPrefix = Split-Path $nginxExe -Parent
    $mimeTypes = Join-Path $nginxPrefix 'conf\mime.types'
    if (-not (Test-Path $mimeTypes)) { Fail ('mime.types not found under ' + $nginxPrefix + '\conf') }
    $dist = Join-Path $repoRoot 'ruoyi-web-vue3-ts\dist'
    if (-not (Test-Path (Join-Path $dist 'index.html'))) { Fail ('frontend dist missing: ' + $dist + ' (run: npm run build:online-demo in ruoyi-web-vue3-ts)') }
    $tpl = Get-Content -LiteralPath (Join-Path $PSScriptRoot '..\nginx\meditrust-online-demo.conf') -Raw
    $confPath = Join-Path $runtime 'nginx.local.conf'
    $conf = $tpl
    $conf = $conf -replace 'include\s+mime\.types;', ('include "' + (Fwd $mimeTypes) + '";')
    $conf = $conf -replace 'root\s+[^;]+ruoyi-web-vue3-ts/dist;', ('root "' + (Fwd $dist) + '";')
    $conf = $conf -replace 'listen\s+127\.0\.0\.1:8088;', ('listen 127.0.0.1:' + $EntryPort + ';')
    $conf = $conf -replace 'proxy_pass\s+http://127\.0\.0\.1:8085/;', ('proxy_pass http://127.0.0.1:' + $serverPort + '/;')
    $conf = $conf -replace '(worker_processes\s+1;)', ('$1' + $nl + 'pid "' + (Fwd (Join-Path $runtime 'nginx.pid')) + '";' + $nl + 'error_log "' + (Fwd (Join-Path $runtime 'nginx-error.log')) + '" warn;')
    $conf = $conf -replace '(http\s*\{)', ('$1' + $nl + '    access_log "' + (Fwd (Join-Path $runtime 'nginx-access.log')) + '";')
    Set-Content -LiteralPath $confPath -Value $conf -Encoding ASCII
    & $nginxExe -t -p $nginxPrefix -c $confPath 2>&1 | ForEach-Object { Info $_ }
    if ($LASTEXITCODE -ne 0) { Fail ('nginx config test failed: ' + $confPath) }
    $nginxPid = Join-Path $runtime 'nginx.pid'
    $already = $false
    if (Test-Path $nginxPid) { $np = (Get-Content $nginxPid -ErrorAction SilentlyContinue | Select-Object -First 1); if ($np -match '^\d+$' -and (Get-Process -Id ([int]$np) -ErrorAction SilentlyContinue)) { $already = $true } }
    if ($already -and -not $Force) { Info ('nginx already running (pid ' + $np + '); use -Force to reload config') }
    elseif ($already -and $Force) { & $nginxExe -s reload -p $nginxPrefix -c $confPath 2>&1 | Out-Null; Info ('nginx reloaded (pid ' + $np + ')') }
    else {
        Start-Process -FilePath $nginxExe -ArgumentList @('-p', $nginxPrefix, '-c', $confPath) -WindowStyle Hidden | Out-Null
        Start-Sleep -Seconds 2
    }
    Set-Content -Path (Join-Path $runtime 'nginx.prefix.txt') -Value $nginxPrefix -Encoding ASCII
    Set-Content -Path (Join-Path $runtime 'nginx.conf.txt') -Value $confPath -Encoding ASCII
    try { $h = Invoke-WebRequest -Uri ('http://127.0.0.1:' + $EntryPort + '/') -UseBasicParsing -TimeoutSec 5; Info ('nginx entry http://127.0.0.1:' + $EntryPort + ' -> HTTP ' + $h.StatusCode + ' (' + $h.Content.Length + ' bytes)') } catch { Fail ('nginx entry not reachable: ' + $_.Exception.Message) }
    Info ('runtime files: ' + $runtime)
}

# --- 4) public tunnel (default: one command brings up local stack + tunnel and prints the URL) ---
if ($SkipTunnel) {
    Info 'local stack only (-SkipTunnel): no public URL opened. Run tunnel-online-demo.ps1 when a public entry is needed.'
} else {
    $tunnelScript = Join-Path $PSScriptRoot 'tunnel-online-demo.ps1'
    $tunnelArgs = @{
        Provider = $TunnelProvider
        EntryPort = $EntryPort
        CpolarExe = $CpolarExe
        NatappExe = $NatappExe
        CpolarHome = $CpolarHome
        NatappConfig = $NatappConfig
        TimeoutSeconds = $TunnelTimeoutSeconds
    }
    if ($AllowInsecureHttpLabOnly) { $tunnelArgs['AllowInsecureHttpLabOnly'] = $true }
    & $tunnelScript @tunnelArgs
    if ($LASTEXITCODE -ne 0) { Fail ('tunnel failed (exit ' + $LASTEXITCODE + '); local entry is still on http://127.0.0.1:' + $EntryPort + '/') }
}
Info ('done. local entry: http://127.0.0.1:' + $EntryPort + '/')
