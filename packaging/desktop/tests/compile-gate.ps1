# compile-gate.ps1 — 后端编译闸门（不依赖 maven）
#
# 为什么需要它：本机没有 mvn，但后端改动一旦引用了不存在的类，工作区就编译不过，
# 而桌面发行包里装的是 12 月的旧 jar，跑起来看不出问题。这个闸门用 javac 直接编译
# ruoyi 全部 src/main，红/绿与 mvn compile 一致，约 30 秒出结果。
#
# 用法：pwsh -File packaging/desktop/tests/compile-gate.ps1
# 退出码：0 = 编译通过；1 = 编译失败（失败信息即用户症状）

$ErrorActionPreference = 'Continue'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..\..')
$backend = Join-Path $root 'HRIP_Backend_match'
$out = Join-Path $root 'build\compile-check'
$work = Join-Path $env:TEMP 'meditrust-compile-gate'

if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Path $out -Force | Out-Null
New-Item -ItemType Directory -Path $work -Force | Out-Null

# 1) 依赖：本机 .m2 里除 sources/javadoc 之外的全部 jar
# javac 的 @argfile 把反斜杠当转义符，所以一律写成正斜杠、不加引号
#
# classpath 不能拿 .m2 全量（3416 个 jar，同 artifact 多版本并存，javac 会撞到
# 错误的版本，报出与本次改动无关的假错误）。这里以发行包里那个 Spring Boot fat jar
# 的 BOOT-INF/lib 清单为准——那是真正跑起来的那套依赖，版本唯一且与 pom 一致。
$fatJar = Join-Path $root 'build\desktop\MediTrust\app\ruoyi-admin.jar'
$libNames = & 'C:\Program Files\Java\jdk-11.0.2\bin\jar.exe' tf $fatJar |
            Where-Object { $_ -match '^BOOT-INF/lib/.*\.jar$' } |
            ForEach-Object { $_ -replace '^BOOT-INF/lib/', '' } |
            Where-Object { $_ -notmatch '^ruoyi-' }   # 各模块源码会一起编译，不能再用旧 jar 遮蔽

$jarPaths = foreach ($n in $libNames) {
  $hit = Get-ChildItem "$env:USERPROFILE\.m2\repository" -Recurse -Filter $n -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($hit) { $hit.FullName -replace '\\', '/' }
}

# lombok 是 provided，不在 fat jar 里；.m2 里还躺着跑不了 JDK 11 的 1.14/1.16
$lombokJar = Get-ChildItem "$env:USERPROFILE\.m2\repository\org\projectlombok\lombok" -Directory |
             Where-Object { $_.Name -match '^1\.18\.\d+$' } |
             Sort-Object { [version]($_.Name) } |
             Select-Object -Last 1 |
             ForEach-Object { Get-ChildItem $_.FullName -Filter 'lombok-*.jar' | Where-Object { $_.Name -notmatch '-(sources|javadoc)\.jar$' } | Select-Object -First 1 }
$cp = (@(($lombokJar.FullName -replace '\\', '/')) + $jarPaths) -join ';'

# 2) 源码：全部模块的 src/main
$srcFiles = Get-ChildItem $backend -Recurse -File -Filter '*.java' |
            Where-Object { $_.FullName -match '\\src\\main\\java\\' } |
            Select-Object -ExpandProperty FullName
$srcFile = Join-Path $work 'sources.txt'
Set-Content -Path $srcFile -Value (($srcFiles -replace '\\', '/') -join "`n") -Encoding UTF8

Write-Host "[compile-gate] 源文件 $($srcFiles.Count) 个，jar $((($cp -split ';')).Count) 个"

$javac = 'C:\Program Files\Java\jdk-11.0.2\bin\javac.exe'
$argsFile = Join-Path $work 'javac.args'
$outFwd = $out -replace '\\', '/'
# 源文件直接铺进同一个 argfile（javac 不支持 @ 套 @）
$lines = @(
  '-encoding', 'UTF-8',
  '-nowarn',
  '-d', $outFwd,
  '-classpath', $cp
) + ($srcFiles -replace '\\', '/')
[IO.File]::WriteAllText($argsFile, ($lines -join "`n"), (New-Object System.Text.UTF8Encoding($false)))

& $javac "@$argsFile" 2>&1 | Tee-Object -Variable javacOut | Select-Object -First 40
$code = $LASTEXITCODE

if ($code -eq 0) {
  Write-Host "[compile-gate] PASS"
  exit 0
} else {
  Write-Host "[compile-gate] FAIL (exit $code)"
  # 只回显错误行，避免把整屏 warning 刷进上下文
  ($javacOut | Select-String -Pattern '错误|error:' | Select-Object -First 10) | ForEach-Object { "  " + $_.Line }
  exit 1
}
