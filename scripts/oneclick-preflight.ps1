<#
.SYNOPSIS
    MediTrust one-click startup preflight (fail-fast).

.DESCRIPTION
    Invoked by the root one-click script after local.env.bat has been loaded.
    Verifies every dependency the one-click local demo needs. When anything is
    missing it prints one complete list of missing items and exits with code 1
    before any service is started. Exit code 0 means all prerequisites are met.

    Windows PowerShell 5.1 compatible; ASCII only (the caller runs chcp 936).
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$RepoRoot
)

$ErrorActionPreference = 'Stop'

try {
    $RepoRoot = (Resolve-Path -LiteralPath $RepoRoot).Path
} catch {
    Write-Output "[FAIL] Repository root not found: $RepoRoot"
    exit 1
}

$script:Missing = New-Object System.Collections.Generic.List[string]
$script:Warnings = New-Object System.Collections.Generic.List[string]

function Add-Missing([string]$message) { [void]$script:Missing.Add($message) }
function Add-Warning([string]$message) { [void]$script:Warnings.Add($message) }

function Get-EnvValue([string]$name) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($null -eq $value) { return '' }
    return $value.Trim()
}

function Test-Blank([string]$value) {
    return [string]::IsNullOrWhiteSpace($value)
}

function Test-TcpPort([string]$hostName, [int]$port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $async = $client.BeginConnect($hostName, $port, $null, $null)
        if (-not $async.AsyncWaitHandle.WaitOne(3000, $false)) { return $false }
        $client.EndConnect($async)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Invoke-Tool([string]$filePath, [string]$arguments) {
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $filePath
    $info.Arguments = $arguments
    $info.UseShellExecute = $false
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.CreateNoWindow = $true
    $process = [System.Diagnostics.Process]::Start($info)
    $stderr = $process.StandardError.ReadToEndAsync()
    $stdout = $process.StandardOutput.ReadToEnd()
    if (-not $process.WaitForExit(20000)) {
        try { $process.Kill() } catch { }
        return @{ ExitCode = -1; Output = $stdout }
    }
    return @{ ExitCode = $process.ExitCode; Output = ($stdout + "`n" + $stderr.Result) }
}

# ---------------------------------------------------------------- env file
$envFile = Join-Path $RepoRoot 'local.env.bat'
if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) {
    Add-Missing ("local.env.bat not found: {0} (copy local.env.bat.example or deploy\local-demo\local-demo.env.example.bat to the repo root and fill in values)" -f $envFile)
}

$requiredEnv = @(
    'DB_PASSWORD',
    'DRUID_PASSWORD',
    'JWT_SECRET',
    'MEDITRUST_SIGN_MASTER_KEY',
    'MEDITRUST_RECORD_KEY',
    'FISCO_EVIDENCE_ADDRESS'
)
$presentEnv = @()
foreach ($name in $requiredEnv) {
    $value = Get-EnvValue $name
    if (Test-Blank $value) {
        Add-Missing ("env {0} is empty" -f $name)
    } elseif ($value -like '*CHANGE_ME*') {
        Add-Missing ("env {0} is still the CHANGE_ME placeholder" -f $name)
    } else {
        $presentEnv += $name
    }
}
if ($presentEnv.Count -gt 0) {
    Write-Output ("[OK] env vars present: {0}" -f ($presentEnv -join ', '))
}

$localDemo = (Get-EnvValue 'MEDITRUST_LOCAL_DEMO') -ieq 'true'
$expose = (Get-EnvValue 'MEDITRUST_EXPOSE_VERIFICATION_CODE') -ieq 'true'
if (-not $localDemo) {
    foreach ($name in @('MAIL_USERNAME', 'MAIL_PASSWORD')) {
        $value = Get-EnvValue $name
        if (Test-Blank $value) {
            Add-Missing ("env {0} is empty (required unless MEDITRUST_LOCAL_DEMO=true)" -f $name)
        } elseif ($value -like '*CHANGE_ME*') {
            Add-Missing ("env {0} is still the CHANGE_ME placeholder" -f $name)
        }
    }
    if ($expose) {
        Add-Missing 'MEDITRUST_EXPOSE_VERIFICATION_CODE=true requires MEDITRUST_LOCAL_DEMO=true'
    }
} else {
    Write-Output '[OK] local-demo mode: SMTP not required (MEDITRUST_LOCAL_DEMO=true)'
}

# ---------------------------------------------------------------- JDK
$javaExe = $null
if (-not (Test-Blank $env:JAVA_HOME)) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path -LiteralPath $candidate -PathType Leaf) { $javaExe = $candidate }
}
if (-not $javaExe) {
    $javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCommand) { $javaExe = $javaCommand.Path }
}
if (-not $javaExe) {
    Add-Missing 'JDK: java.exe not found (set JAVA_HOME to a JDK or add java to PATH)'
} else {
    $result = Invoke-Tool $javaExe '-version'
    if ($result.ExitCode -ne 0) {
        Add-Missing ("JDK: {0} -version failed (exit {1})" -f $javaExe, $result.ExitCode)
    } else {
        $firstLine = (($result.Output -split "`r?`n") | Where-Object { $_.Trim() -ne '' } | Select-Object -First 1)
        Write-Output ("[OK] JDK: {0} ({1})" -f $javaExe, $firstLine.Trim())
    }
}

# ---------------------------------------------------------------- Node / npm
$nodeCommand = Get-Command node.exe -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $nodeCommand) {
    Add-Missing 'Node.js: node.exe not found on PATH'
} else {
    $result = Invoke-Tool $nodeCommand.Path '--version'
    if ($result.ExitCode -ne 0) {
        Add-Missing ("Node.js: {0} --version failed (exit {1})" -f $nodeCommand.Path, $result.ExitCode)
    } else {
        Write-Output ("[OK] Node.js: {0} ({1})" -f $nodeCommand.Path, $result.Output.Trim())
    }
}
$npmCommand = Get-Command npm.cmd -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $npmCommand) {
    Add-Missing 'npm: npm.cmd not found on PATH'
}

# ---------------------------------------------------------------- build artifacts
$backendDir = Join-Path $RepoRoot 'HRIP_Backend_match'
$frontendDir = Join-Path $RepoRoot 'ruoyi-web-vue3-ts'

$jarPath = Join-Path $backendDir 'ruoyi-admin\target\ruoyi-admin.jar'
if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) {
    Add-Missing ("backend build artifact missing: {0} (build: cd HRIP_Backend_match and run mvn -pl ruoyi-admin -am package -DskipTests)" -f $jarPath)
} else {
    Write-Output ("[OK] backend jar: {0}" -f $jarPath)
}

$distIndex = Join-Path $frontendDir 'dist\index.html'
if (-not (Test-Path -LiteralPath $distIndex -PathType Leaf)) {
    Add-Missing ("frontend build artifact missing: {0} (build: cd ruoyi-web-vue3-ts and run npm ci --legacy-peer-deps then npm run build:prod)" -f $distIndex)
} else {
    Write-Output ("[OK] frontend dist: {0}" -f $distIndex)
}

$viteBin = Join-Path $frontendDir 'node_modules\.bin\vite.cmd'
if (-not (Test-Path -LiteralPath $viteBin -PathType Leaf)) {
    Add-Missing ("frontend dependencies missing: {0} (run: cd ruoyi-web-vue3-ts and npm ci --legacy-peer-deps)" -f $viteBin)
}

# ---------------------------------------------------------------- MySQL
$dbUrl = Get-EnvValue 'DB_URL'
if (Test-Blank $dbUrl) { $dbUrl = 'jdbc:mysql://localhost:3306/meditrust' }
$dbMatch = [regex]::Match($dbUrl, '^jdbc:mysql://(?<host>[^/:?]+)(?::(?<port>\d+))?/')
if (-not $dbMatch.Success) {
    Add-Missing ("DB_URL is not a valid jdbc:mysql:// URL: {0}" -f $dbUrl)
} else {
    $dbHost = $dbMatch.Groups['host'].Value
    if ($dbHost -ieq 'localhost') { $dbHost = '127.0.0.1' }
    $dbPort = 3306
    if ($dbMatch.Groups['port'].Success) { $dbPort = [int]$dbMatch.Groups['port'].Value }
    if (Test-TcpPort $dbHost $dbPort) {
        Write-Output ("[OK] MySQL reachable at {0}:{1}" -f $dbHost, $dbPort)
    } else {
        Add-Missing ("MySQL is not reachable at {0}:{1} (start MySQL or fix DB_URL)" -f $dbHost, $dbPort)
    }
}

# ---------------------------------------------------------------- Redis
if (Test-TcpPort '127.0.0.1' 6379) {
    Write-Output '[OK] Redis reachable at 127.0.0.1:6379'
} else {
    Add-Missing 'Redis is not reachable at 127.0.0.1:6379 (start Redis; login and tokens need it)'
}

# ---------------------------------------------------------------- FISCO node
$fiscoNodes = Get-EnvValue 'FISCO_NODES'
if (Test-Blank $fiscoNodes) { $fiscoNodes = '127.0.0.1:20200' }
$nodes = @()
foreach ($part in ($fiscoNodes -split ',')) {
    if (-not (Test-Blank $part)) { $nodes += $part.Trim() }
}
$reachableNode = $null
foreach ($node in $nodes) {
    $nodeMatch = [regex]::Match($node, '^(?<host>\[[^\]]+\]|[^:]+):(?<port>\d+)$')
    if (-not $nodeMatch.Success) { continue }
    $nodeHost = $nodeMatch.Groups['host'].Value
    if ($nodeHost -ieq 'localhost') { $nodeHost = '127.0.0.1' }
    if ($nodeHost.StartsWith('[') -and $nodeHost.EndsWith(']')) { $nodeHost = $nodeHost.Substring(1, $nodeHost.Length - 2) }
    $nodePort = [int]$nodeMatch.Groups['port'].Value
    if (Test-TcpPort $nodeHost $nodePort) { $reachableNode = $node; break }
}
if ($reachableNode) {
    Write-Output ("[OK] FISCO node reachable at {0}" -f $reachableNode)
} else {
    Add-Warning ("FISCO node is not reachable (FISCO_NODES={0}); evidence degrades to local markers, backend still starts" -f $fiscoNodes)
}

# ---------------------------------------------------------------- FISCO group
$groupIdSetting = Get-EnvValue 'FISCO_GROUP_ID'
if (Test-Blank $groupIdSetting) { $groupIdSetting = '1' }
$groupId = 0
if (-not [int]::TryParse($groupIdSetting, [ref]$groupId) -or $groupId -le 0) {
    Add-Missing ("FISCO_GROUP_ID must be a positive integer (default 1): {0}" -f $groupIdSetting)
} else {
    Write-Output ("[OK] FISCO group id: {0}" -f $groupId)
}

# ---------------------------------------------------------------- FISCO certs / account
$certSetting = Get-EnvValue 'FISCO_CERT_PATH'
if (Test-Blank $certSetting) { $certSetting = 'secrets\fisco\conf' }
if (-not [System.IO.Path]::IsPathRooted($certSetting)) { $certSetting = Join-Path $backendDir $certSetting }
$certMissing = @()
foreach ($certFile in @('ca.crt', 'sdk.crt', 'sdk.key')) {
    if (-not (Test-Path -LiteralPath (Join-Path $certSetting $certFile) -PathType Leaf)) { $certMissing += $certFile }
}
if ($certMissing.Count -gt 0) {
    Add-Missing ("FISCO SDK certificates missing in {0}: {1} (set FISCO_CERT_PATH to the folder holding ca.crt/sdk.crt/sdk.key)" -f $certSetting, ($certMissing -join ', '))
} else {
    Write-Output ("[OK] FISCO SDK certificates: {0}" -f $certSetting)
}

# #129: the runtime account is the NEW hot account, stored as a MEDITRUST encrypted PEM outside the
# packaged resources. There is no default account filename and no default/empty password. A plaintext
# PKCS8/SDK PEM (or the old leaked 0Admin_key files) is rejected, and no old address is whitelisted.
$accountSetting = Get-EnvValue 'FISCO_ACCOUNT_FILE_PATH'
if (Test-Blank $accountSetting) {
    Add-Missing 'FISCO_ACCOUNT_FILE_PATH is not set: point it at the new hot account MEDITRUST encrypted PEM (docs/v2-governance-runbook.md); there is no default account key'
} else {
    if ($accountSetting -like '*CHANGE_ME*') {
        Add-Missing 'FISCO_ACCOUNT_FILE_PATH is still a CHANGE_ME placeholder'
    }
    if (-not [System.IO.Path]::IsPathRooted($accountSetting)) { $accountSetting = Join-Path $backendDir $accountSetting }
    $accountFile = $accountSetting
    if (-not (Test-Path -LiteralPath $accountFile -PathType Leaf)) {
        Add-Missing ("FISCO hot account key missing: {0} (set FISCO_ACCOUNT_FILE_PATH to an existing local encrypted PEM outside the packaged resources)" -f $accountFile)
    } else {
        $armorLine = '-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----'
        $isEncryptedHotPem = $false
        try { $isEncryptedHotPem = [bool](Select-String -LiteralPath $accountFile -SimpleMatch -Pattern $armorLine -Quiet) } catch { $isEncryptedHotPem = $false }
        if (-not $isEncryptedHotPem) {
            Add-Missing ("FISCO hot account key is not a MEDITRUST encrypted PEM ({0}): plaintext SDK PKCS8 keys are rejected; generate a new hot account with v2-ops generate-hot-account" -f $accountFile)
        } else {
            Write-Output ("[OK] FISCO hot account encrypted PEM: {0}" -f $accountFile)
        }
    }
}
$accountPassword = Get-EnvValue 'FISCO_ACCOUNT_PASSWORD'
if (Test-Blank $accountPassword) {
    Add-Missing 'env FISCO_ACCOUNT_PASSWORD is empty: the hot account PEM password is required at runtime (there is no default or empty password)'
} elseif ($accountPassword -like '*CHANGE_ME*') {
    Add-Missing 'env FISCO_ACCOUNT_PASSWORD is still the CHANGE_ME placeholder'
} else {
    Write-Output '[OK] env FISCO_ACCOUNT_PASSWORD is present (value not printed)'
}
if ((Test-Path Env:FISCO_OWNER_PRIVATE_KEY) -and -not (Test-Blank (Get-EnvValue 'FISCO_OWNER_PRIVATE_KEY'))) {
    Add-Missing 'FISCO_OWNER_PRIVATE_KEY is present in the runtime environment: the owner key is offline-ops-only and must be removed before starting the backend (only the encrypted hot account is allowed at runtime)'
}

$evidenceAddress = Get-EnvValue 'FISCO_EVIDENCE_ADDRESS'
if (-not (Test-Blank $evidenceAddress) -and $evidenceAddress -notlike '*CHANGE_ME*') {
    if ($evidenceAddress -notmatch '^0x[0-9a-fA-F]{40}$') {
        Add-Missing ("FISCO_EVIDENCE_ADDRESS is not a 0x-prefixed 20-byte address: {0}" -f $evidenceAddress)
    } elseif ($evidenceAddress -match '^0x0{40}$') {
        Add-Warning 'FISCO_EVIDENCE_ADDRESS is the zero placeholder: the backend starts but on-chain evidence degrades to local markers (no real transaction).'
    }
}

foreach ($warning in $script:Warnings) { Write-Output ("[WARN] " + $warning) }

if ($script:Missing.Count -gt 0) {
    Write-Output ''
    Write-Output ("[FAIL] One-click preflight found {0} missing item(s):" -f $script:Missing.Count)
    foreach ($item in $script:Missing) { Write-Output ("  - " + $item) }
    Write-Output ''
    Write-Output 'Nothing was started. Fix the items above and run the one-click script again.'
    exit 1
}

Write-Output ''
Write-Output '[OK] One-click preflight passed.'
exit 0
