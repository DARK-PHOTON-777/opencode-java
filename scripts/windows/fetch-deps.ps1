# Download the Java libraries we build against into .\libs (plain javac, no build tool). Idempotent.
. "$PSScriptRoot\common.ps1"
New-Item -ItemType Directory -Force libs | Out-Null
$repo = 'https://repo1.maven.org/maven2'
$deps = @(
  @('com/fasterxml/jackson/core/jackson-databind', 'jackson-databind', '2.18.2'),
  @('com/fasterxml/jackson/core/jackson-core', 'jackson-core', '2.18.2'),
  @('com/fasterxml/jackson/core/jackson-annotations', 'jackson-annotations', '2.18.2'),
  @('org/yaml/snakeyaml', 'snakeyaml', '2.3'),
  @('org/assertj/assertj-core', 'assertj-core', '3.26.3'),
  @('org/junit/platform/junit-platform-console-standalone', 'junit-platform-console-standalone', '1.11.3'),
  @('com/h2database/h2', 'h2', '2.3.232')
)
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$ProgressPreference = 'SilentlyContinue'
foreach ($d in $deps) {
  $jar = "$($d[1])-$($d[2]).jar"
  $dest = Join-Path 'libs' $jar
  if (Test-Path $dest) { Write-Host "  have  $jar"; continue }
  Write-Host "  fetch $jar"
  Invoke-WebRequest -UseBasicParsing -Uri "$repo/$($d[0])/$($d[2])/$jar" -OutFile $dest
}
