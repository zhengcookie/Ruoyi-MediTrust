$ErrorActionPreference = 'Stop'
$repo = Join-Path $env:USERPROFILE '.m2\repository'
$cp = @(
    "$repo\com\fasterxml\jackson\core\jackson-databind\2.13.5\jackson-databind-2.13.5.jar",
    "$repo\com\fasterxml\jackson\core\jackson-core\2.13.5\jackson-core-2.13.5.jar",
    "$repo\com\fasterxml\jackson\core\jackson-annotations\2.13.5\jackson-annotations-2.13.5.jar",
    "$repo\org\springframework\spring-context\5.3.21\spring-context-5.3.21.jar"
) -join ';'
$out = Join-Path ([System.IO.Path]::GetTempPath()) ("factory-fictional-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $out | Out-Null
$main = Join-Path $PSScriptRoot '..\main\java\com\ruoyi\system\guideline'
$test = Join-Path $PSScriptRoot 'java\com\ruoyi\system\guideline\FactoryFictionalDemoOfflineTest.java'
try {
    javac -encoding UTF-8 -cp $cp -d $out "$main\GuidelineService.java" "$main\FactoryFictionalDemo.java" $test
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
    java -cp "$out;$cp" com.ruoyi.system.guideline.FactoryFictionalDemoOfflineTest
    if ($LASTEXITCODE -ne 0) { throw 'Offline test failed' }
} finally {
    Remove-Item -LiteralPath $out -Recurse -Force
}
