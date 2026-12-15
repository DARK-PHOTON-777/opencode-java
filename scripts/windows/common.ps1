# Shared helpers for the Windows scripts (dot-sourced). Needs JDK 21 (javac, jar, java) on PATH.
$ErrorActionPreference = 'Stop'
$Root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
Set-Location $Root

function Assert-Jdk {
  foreach ($t in 'java', 'javac', 'jar') {
    if (-not (Get-Command $t -ErrorAction SilentlyContinue)) { throw "$t not found on PATH (JDK 21+ required)" }
  }
}

# Run a native command and fail the script on a non-zero exit code.
function Invoke-Native {
  param([string]$Exe, [string[]]$ArgList)
  & $Exe @ArgList
  if ($LASTEXITCODE -ne 0) { throw "$Exe failed with exit code $LASTEXITCODE" }
}

# Write the given .java files to an @argfile (avoids the cmd.exe line-length limit) and run javac.
function Invoke-Javac {
  param([string]$Classpath, [string]$OutDir, [string[]]$Files)
  $list = [System.IO.Path]::GetTempFileName()
  try {
    $Files | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' } | Set-Content -Encoding ASCII $list
    Invoke-Native javac @('--release', '21', '-nowarn', '-cp', $Classpath, '-d', $OutDir, "@$list")
  } finally { Remove-Item $list -ErrorAction SilentlyContinue }
}

function Get-JavaFiles {
  param([string[]]$Dirs)
  $Dirs | Where-Object { Test-Path $_ } |
    ForEach-Object { Get-ChildItem $_ -Recurse -Filter *.java | ForEach-Object { $_.FullName } }
}

function Get-MainSources {
  $dirs = @('effect4j\src') + (Get-ChildItem packages -Directory | ForEach-Object { Join-Path $_.FullName 'src' })
  Get-JavaFiles $dirs
}
