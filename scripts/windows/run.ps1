# Run the CLI from source: compiles to out\ on first use, then launches opencode.cli.Main.
# Usage:  powershell -ExecutionPolicy Bypass -File scripts\windows\run.ps1 --dir . -p "hello"
. "$PSScriptRoot\common.ps1"
Assert-Jdk
if (-not (Test-Path libs)) { & "$PSScriptRoot\fetch-deps.ps1" }
if (-not (Test-Path out\opencode\cli\Main.class)) {
  New-Item -ItemType Directory -Force out | Out-Null
  Invoke-Javac 'libs/*' 'out' (Get-MainSources)
}
Invoke-Native java (@('-cp', 'out;libs/*', 'opencode.cli.Main') + $args)
