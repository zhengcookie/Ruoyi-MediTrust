# Local browser harness

TEST ONLY. Roles supplied through X-Test-Role are freely forgeable. This is not authentication, and the harness must never be exposed to an untrusted network. It starts only the existing isolated MockMvc context, not the production application. Data is in memory; no database, Redis, or chain is used.

The bridge reuses GuidelineMvcTest.TestContext and its test dependencies. First run the existing Maven test in guideline-mvc-test to populate target/test-classes and its Surefire XML report. On Windows PowerShell from the repository root, use available unoccupied ports and a JDK 11 or later:

```powershell
$report = [xml](Get-Content 'HRIP_Backend_match/guideline-mvc-test/target/surefire-reports/TEST-com.ruoyi.test.GuidelineMvcTest.xml' -Raw)
$cp = ($report.testsuite.properties.property | Where-Object name -eq 'java.class.path').value
$out = Join-Path $env:TEMP 'guideline-browser-classes'
New-Item -ItemType Directory -Force $out | Out-Null
javac -encoding UTF-8 -cp $cp -d $out HRIP_Backend_match/guideline-mvc-test/browser-harness/Bridge.java
java -cp "$out;$cp" com.ruoyi.test.Bridge 51971
```

In a second shell, from ruoyi-web-vue3-ts:

```powershell
$env:HARNESS_API_PORT='51971'; $env:HARNESS_VITE_PORT='51972'
node node_modules/vite/bin/vite.js --config browser-harness/vite.config.mjs
```

Open http://127.0.0.1:51972/. Both listeners bind 127.0.0.1; Vite fails rather than selecting a different port. Stop both processes after the run and remove the temporary class directory. The Surefire classpath is machine-specific; regenerate the report if the project or dependencies move.
