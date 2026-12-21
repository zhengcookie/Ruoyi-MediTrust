param(
    [ValidateSet('cpolar','natapp')]
    [string]$Provider = 'cpolar',
    [int]$EntryPort = 8088,
    [string]$CpolarExe = $env:CPOLAR_EXE,
    [string]$NatappExe = $env:NATAPP_EXE,
    [string]$CpolarHome = $env:CPOLAR_HOME,
    [string]$NatappConfig = $env:NATAPP_CONFIG,
    [int]$TimeoutSeconds = 45,
    [switch]$AllowInsecureHttpLabOnly
)
# MediTrust online-demo tunnel (issue #92).
# Exposes ONLY the local Nginx entry (default http://127.0.0.1:8088) through a free tunnel:
#   cpolar Free = primary (random https://*.cpolar.top URL)
#   natapp Free = vendor HTTP-only (official HTTPS requires a paid VIP_1+ tunnel). It is
#                 NOT a supported public demo entry: normal mode rejects any http:// URL.
# Auth credentials are read from the provider's own config outside the repo (never stored here).
# Prints the URL as issued by the provider, then verify the origin is in MEDITRUST_CORS_ALLOWED_ORIGINS.
# -AllowInsecureHttpLabOnly opts into an unencrypted HTTP URL for local lab diagnostics only:
# never use it for demo-account logins/credentials or real data; this is not a supported demo entry.
$ErrorActionPreference = 'Stop'
$runtime = Join-Path $PSScriptRoot '..\.runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
$runtime = (Resolve-Path $runtime).Path
function Fail([string]$msg) { Write-Host ('[tunnel][ERROR] ' + $msg) -ForegroundColor Red; exit 1 }
function Info([string]$msg) { Write-Host ('[tunnel] ' + $msg) }

# refuse to open a second tunnel of the same kind
foreach ($name in @('cpolar','natapp')) {
    $pf = Join-Path $runtime ($name + '.pid')
    if (Test-Path $pf) {
        $old = (Get-Content $pf | Select-Object -First 1)
        if ($old -and (Get-Process -Id $old -ErrorAction SilentlyContinue)) { Fail ($name + ' tunnel already running (pid ' + $old + '); run stop-online-demo.ps1 first') }
    }
}

# the local entry must answer before opening a public URL
try { $h = Invoke-WebRequest -Uri ('http://127.0.0.1:' + $EntryPort + '/') -UseBasicParsing -TimeoutSec 5; if ($h.StatusCode -ne 200) { throw ('HTTP ' + $h.StatusCode) } } catch { Fail ('local entry not reachable on 127.0.0.1:' + $EntryPort + '; run start-online-demo.ps1 first (' + $_.Exception.Message + ')') }
Info ('local entry OK: http://127.0.0.1:' + $EntryPort + '/ (HTTP 200)')

# never leave a previous run's URL looking current if this run fails
Remove-Item -Force (Join-Path $runtime 'public-url.txt'), (Join-Path $runtime 'public-url-lab-only.txt') -ErrorAction SilentlyContinue

$log = Join-Path $runtime ($Provider + '.log')
$errLog = Join-Path $runtime ($Provider + '.err.log')
Remove-Item -Force $log, $errLog -ErrorAction SilentlyContinue

if ($Provider -eq 'cpolar') {
    if (-not $CpolarExe) { $c = Get-Command cpolar -ErrorAction SilentlyContinue; if ($c) { $CpolarExe = $c.Source } }
    if (-not $CpolarExe -or -not (Test-Path $CpolarExe)) { Fail 'cpolar.exe not found; pass -CpolarExe <path to cpolar.exe> or set CPOLAR_EXE' }
    $exe = (Resolve-Path $CpolarExe).Path
    $cfg = if ($CpolarHome) { Join-Path $CpolarHome '.cpolar\cpolar.yml' } else { Join-Path $env:USERPROFILE '.cpolar\cpolar.yml' }
    if (-not (Test-Path $cfg)) { Fail ('cpolar config not found: ' + $cfg + ' (run cpolar authtoken <token> once, or pass -CpolarHome <dir containing .cpolar\cpolar.yml>)') }
    if (-not (Select-String -LiteralPath $cfg -Pattern '^\s*authtoken\s*:\s*\S+' -Quiet)) { Fail ('cpolar config has no authtoken: ' + $cfg + ' (run: cpolar authtoken <your-free-token>)') }
    $savedHome = $env:HOME; $savedProfile = $env:USERPROFILE
    try {
        if ($CpolarHome) { $env:HOME = $CpolarHome; $env:USERPROFILE = $CpolarHome }
        $proc = Start-Process -FilePath $exe -ArgumentList @('http', ('127.0.0.1:' + $EntryPort), '-log=stdout') -RedirectStandardOutput $log -RedirectStandardError $errLog -WindowStyle Hidden -PassThru
    } finally { $env:HOME = $savedHome; $env:USERPROFILE = $savedProfile }
    $pattern = 'https://[a-z0-9-]+(?:\.[a-z0-9-]+)*\.cpolar\.(?:top|cn|io)'
    # cpolar.exe on Windows is a GUI-subsystem binary: its stdout/stderr redirects are empty,
    # so the public URL is read from its local web UI (127.0.0.1:4040) which embeds the tunnel state as JSON.
    $cpolarUi = 'http://127.0.0.1:4040/'
} else {
    if (-not $NatappExe) { $c = Get-Command natapp -ErrorAction SilentlyContinue; if ($c) { $NatappExe = $c.Source } }
    if (-not $NatappExe -or -not (Test-Path $NatappExe)) { Fail 'natapp.exe not found; pass -NatappExe <path to natapp.exe> or set NATAPP_EXE' }
    if (-not $NatappConfig -or -not (Test-Path $NatappConfig)) { Fail 'natapp config (ini with authtoken) not found; pass -NatappConfig <path to natapp.ini> or set NATAPP_CONFIG' }
    $exe = (Resolve-Path $NatappExe).Path
    # -log=stdout/-loglevel=INFO: config.ini may set log=none, which hides the
    # "Tunnel established at ..." line this script parses; CLI flags override config.ini.
    $proc = Start-Process -FilePath $exe -ArgumentList @('-config=' + $NatappConfig, '-log=stdout', '-loglevel=INFO') -RedirectStandardOutput $log -RedirectStandardError $errLog -WindowStyle Hidden -PassThru
    # natapp Free Web tunnels are HTTP-only (official HTTPS option is VIP_1+ paid).
    # Parse it so normal mode can reject it with an honest explanation below.
    $pattern = 'https?://[a-z0-9-]+\.natappfree\.cc'
}
Set-Content -Path (Join-Path $runtime ($Provider + '.pid')) -Value $proc.Id -Encoding ASCII
Info ($Provider + ' started (pid ' + $proc.Id + '), waiting for public URL ...')

$url = $null
for ($i = 0; $i -lt $TimeoutSeconds; $i++) {
    Start-Sleep -Seconds 1
    if ($proc.HasExited) { break }
    foreach ($f in @($log, $errLog)) {
        if (Test-Path $f) {
            $m = Select-String -LiteralPath $f -Pattern $pattern -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($m) { $url = $m.Matches[0].Value; break }
        }
    }
    if (-not $url -and $Provider -eq 'cpolar') {
        try {
            $ui = Invoke-WebRequest -Uri $cpolarUi -UseBasicParsing -TimeoutSec 3
            $uiText = if ($ui.Content -is [byte[]]) { [System.Text.Encoding]::UTF8.GetString($ui.Content) } else { [string]$ui.Content }
            $mm = [regex]::Matches($uiText, $pattern)
            if ($mm.Count -gt 0) { $url = $mm[0].Value }
        } catch { }
    }
    if ($url) { break }
}
if (-not $url) {
    & taskkill.exe /PID $proc.Id /T /F 2>&1 | Out-Null
    Remove-Item -Force (Join-Path $runtime ($Provider + '.pid')) -ErrorAction SilentlyContinue
    $tail = ''; if (Test-Path $log) { $tail = (Get-Content $log -Tail 6) -join ' | ' }
    Fail ('no public URL found in ' + $TimeoutSeconds + 's. Last log: ' + $tail + ' (see ' + $log + ')')
}
Info ('public URL: ' + $url)
if ($url.StartsWith('http://')) {
    if (-not $AllowInsecureHttpLabOnly) {
        & taskkill.exe /PID $proc.Id /T /F 2>&1 | Out-Null
        Remove-Item -Force (Join-Path $runtime ($Provider + '.pid')) -ErrorAction SilentlyContinue
        Fail ('refusing insecure HTTP public URL ' + $url + ': HTTPS-only is required for the shared demo entry. natapp Free is HTTP-only by vendor limitation (official HTTPS is paid VIP_1+); choose an HTTPS-capable tunnel such as cpolar. Only explicit local lab diagnostics may pass -AllowInsecureHttpLabOnly; never send demo-account credentials over HTTP.')
    }
    Info 'LAB-ONLY INSECURE HTTP MODE: this URL has NO transport encryption and is not a supported demo login entry. Use fictional lab data for diagnostics only; do not send demo-account credentials or real data over this URL.'
}

# Probe the public entry. cpolar DNS may take a few seconds after the URL appears.
$ok = $false
for ($i = 0; $i -lt 20; $i++) {
    try { $r = Invoke-WebRequest -Uri ($url + '/') -UseBasicParsing -TimeoutSec 10; if ($r.StatusCode -eq 200) { $ok = $true; break } } catch { }
    Start-Sleep -Seconds 2
}
if (-not $ok) { Info ('WARN: public probe not 200 yet; tunnel pid ' + $proc.Id + ' is still running. Check ' + $log + ' or retry the URL shortly.') }
else { Info ('public probe OK: ' + $url + '/ -> HTTP 200 (' + $r.Content.Length + ' bytes)') }
$urlFile = if ($url.StartsWith('http://')) { Join-Path $runtime 'public-url-lab-only.txt' } else { Join-Path $runtime 'public-url.txt' }
Set-Content -Path $urlFile -Value $url -Encoding ASCII
Info ('wrote ' + $urlFile)
if ($url.StartsWith('http://')) {
    Info 'lab-only URL was NOT written to public-url.txt; do not put an HTTP origin in shared demo CORS config.'
} else {
    Info 'IMPORTANT: add this https origin (scheme://host) to MEDITRUST_CORS_ALLOWED_ORIGINS in the local env file, then restart backend with start-online-demo.ps1 -Force -SkipChain -SkipNginx -SkipTunnel - see RUNBOOK.md CORS step.'
}
Info ('stop: stop-online-demo.ps1 (also stops nginx/backend; closes the public URL)')
exit 0
