# Build dist\opencode.jar (+ dist\lib\*.jar) so the CLI runs on any JDK 21 with no build tool.
# Usage (PowerShell):  powershell -ExecutionPolicy Bypass -File scripts\windows\package.ps1
. "$PSScriptRoot\common.ps1"
Assert-Jdk
if (-not (Test-Path libs)) { & "$PSScriptRoot\fetch-deps.ps1" }
Remove-Item -Recurse -Force out-dist, dist -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force out-dist, dist\lib | Out-Null
Invoke-Javac 'libs/*' 'out-dist' (Get-MainSources)
Invoke-Native jar @('--create', '--file', 'dist\opencode.jar', '--main-class', 'opencode.cli.Main', '-C', 'out-dist', '.')
Copy-Item libs\jackson-*.jar, libs\snakeyaml-*.jar dist\lib\
# Launchers: cmd.exe (CRLF) and a bash one for Git Bash / WSL / Linux.
$cmd = "@echo off`r`nset `"D=%~dp0`"`r`njava -cp `"%D%opencode.jar;%D%lib\*`" opencode.cli.Main %*`r`n"
[IO.File]::WriteAllText((Join-Path $Root 'dist\opencode.cmd'), $cmd)
$sh = "#!/usr/bin/env bash`nD=`"`$(cd `"`$(dirname `"`$0`")`" && pwd)`"`nexec java -cp `"`$D/opencode.jar:`$D/lib/*`" opencode.cli.Main `"`$@`"`n"
[IO.File]::WriteAllText((Join-Path $Root 'dist\opencode'), $sh)
Remove-Item -Recurse -Force out-dist
Write-Host 'built dist\ - copy that folder to the target machine (needs only java 21 on PATH)'
