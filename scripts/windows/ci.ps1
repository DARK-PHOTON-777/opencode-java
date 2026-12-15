# Compile everything and run all tests with plain javac + the JUnit console jar.
. "$PSScriptRoot\common.ps1"
Assert-Jdk
& "$PSScriptRoot\fetch-deps.ps1"
Remove-Item -Recurse -Force out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force out | Out-Null

$main = @(Get-MainSources)
Write-Host "=== compile main ($($main.Count) files) ==="
Invoke-Javac 'libs/*' 'out' $main

$testDirs = @('effect4j\test') + (Get-ChildItem packages -Directory | ForEach-Object { Join-Path $_.FullName 'test' })
$tests = @(Get-JavaFiles $testDirs)
if ($tests.Count -gt 0) {
  Write-Host "=== compile tests ($($tests.Count) files) ==="
  Invoke-Javac 'out;libs/*' 'out' $tests
}

$junit = (Get-ChildItem libs\junit-platform-console-standalone-*.jar | Select-Object -First 1).FullName
$cp = @('out') + (Get-ChildItem libs\assertj-core-*.jar, libs\jackson-*.jar, libs\snakeyaml-*.jar | ForEach-Object { $_.FullName })
Write-Host '=== run tests ==='
Invoke-Native java @('-jar', $junit, 'execute', '--class-path', ($cp -join ';'), '--scan-classpath=out', '--disable-banner', '--details=tree')
