<#
.SYNOPSIS
  Network probe for the opencode-java HTTP path (Windows PowerShell 5.1 or PowerShell 7).

.DESCRIPTION
  1. Prints diagnostics: system proxy, env proxies, DNS, direct TCP/443, the TLS certificate issuer.
  2. Runs the same four requests (liveliness, models, chat, streaming chat) through Invoke-RestMethod,
     Invoke-WebRequest and several curl.exe flag sets.
  3. Runs HttpProbe.java (the JVM matrix) unless -SkipJava.
  Reads provider.baseUrl / apiKey / model from opencode.json like the real CLI ({env:VAR} supported).
  The API key is never printed or written to a report.

.EXAMPLE
  $env:OPENAI_API_KEY = "sk-..."
  .\scripts\nettest\Test-HttpProbe.ps1 -ConfigPath .\opencode.json

.EXAMPLE
  .\scripts\nettest\Test-HttpProbe.ps1 -BaseUrl https://llm.spectrya.io/v1 -Model default -ApiKey sk-...
#>
[CmdletBinding()]
param(
  [string]$ConfigPath,
  [string]$BaseUrl,
  [string]$ApiKey,
  [string]$Model,
  [switch]$SkipJava,
  [switch]$NoStream
)

$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest is very slow with the progress bar on 5.1
$ReportFile = Join-Path (Get-Location) 'http-probe-report-powershell.txt'

# ---------------------------------------------------------------- config

function Remove-JsonComments([string]$s) {
  $o = New-Object System.Text.StringBuilder
  $inStr = $false
  for ($i = 0; $i -lt $s.Length; $i++) {
    $c = $s[$i]
    if ($inStr) {
      [void]$o.Append($c)
      if ($c -eq '\' -and $i + 1 -lt $s.Length) { $i++; [void]$o.Append($s[$i]) }
      elseif ($c -eq '"') { $inStr = $false }
      continue
    }
    if ($c -eq '"') { $inStr = $true; [void]$o.Append($c); continue }
    if ($c -eq '/' -and $i + 1 -lt $s.Length -and $s[$i + 1] -eq '/') {
      while ($i -lt $s.Length -and $s[$i] -ne "`n") { $i++ }
      [void]$o.Append("`n"); continue
    }
    if ($c -eq '/' -and $i + 1 -lt $s.Length -and $s[$i + 1] -eq '*') {
      $i += 2
      while ($i + 1 -lt $s.Length -and -not ($s[$i] -eq '*' -and $s[$i + 1] -eq '/')) { $i++ }
      $i++; continue
    }
    [void]$o.Append($c)
  }
  $o.ToString()
}

function Get-CfgField([string]$text, [string]$name) {
  $m = [regex]::Match($text, '"' + $name + '"\s*:\s*"((?:[^"\\]|\\.)*)"')
  if ($m.Success) { return $m.Groups[1].Value }
  $null
}

$cfgNotes = @()
$files = @()
if ($ConfigPath) { $files += $ConfigPath }
else {
  $files += (Join-Path $HOME '.config\opencode\opencode.json')
  $files += (Join-Path $HOME '.config\opencode\opencode.jsonc')
  $files += (Join-Path (Get-Location) 'opencode.json')
  $files += (Join-Path (Get-Location) 'opencode.jsonc')
}
$cfgBase = $null; $cfgKey = $null; $cfgModel = $null
foreach ($f in $files) {
  if (-not (Test-Path $f -PathType Leaf)) { continue }
  $t = Remove-JsonComments (Get-Content -Raw $f)
  $t = [regex]::Replace($t, '\{env:([^}]+)\}', {
      param($m)
      $v = [Environment]::GetEnvironmentVariable($m.Groups[1].Value)
      if ($null -eq $v) { $script:cfgNotes += "env var $($m.Groups[1].Value) is NOT set (substituted as empty)"; $v = '' }
      $v.Replace('\', '\\').Replace('"', '\"')
    })
  $cfgNotes += "read $f"
  $b = Get-CfgField $t 'baseUrl'; $k = Get-CfgField $t 'apiKey'; $m2 = Get-CfgField $t 'model'
  if ($b) { $cfgBase = $b }
  if ($null -ne $k) { $cfgKey = $k }
  if ($m2) { $cfgModel = $m2 }
}
if (-not $BaseUrl) { $BaseUrl = $cfgBase }
if (-not $ApiKey)  { $ApiKey = $cfgKey }
if (-not $Model)   { $Model = $cfgModel }
if (-not $BaseUrl -or -not $Model) {
  Write-Host 'ERROR: need provider.baseUrl and provider.model (opencode.json, or -BaseUrl / -Model).' -ForegroundColor Red
  exit 2
}
$BaseUrl = $BaseUrl.TrimEnd('/')
$uri = [uri]$BaseUrl
$Origin = $uri.GetLeftPart([System.UriPartial]::Authority)
$TargetHost = $uri.Host
$TargetPort = if ($uri.Port -gt 0) { $uri.Port } else { 443 }

$report = New-Object System.Collections.ArrayList
function Say([string]$line, [string]$color) {
  if ($color) { Write-Host $line -ForegroundColor $color } else { Write-Host $line }
  [void]$report.Add($line)
}
function Mask([string]$u) { if ($u) { [regex]::Replace($u, '//[^/@]*@', '//***:***@') } }
function Clip([string]$s, [int]$n) {
  if ($null -eq $s) { return '' }
  $s = [regex]::Replace($s, '\s+', ' ').Trim()
  if ($s.Length -le $n) { $s } else { $s.Substring(0, $n) + '...' }
}

Say '=== opencode-java HTTP probe (PowerShell) ==='
Say ("PowerShell : {0} ({1}) on {2}" -f $PSVersionTable.PSVersion, $PSVersionTable.PSEdition, [Environment]::OSVersion.VersionString)
$cfgNotes | ForEach-Object { Say "config     : $_" }
Say "baseUrl    : $BaseUrl"
Say "model      : $Model"
Say ("apiKey     : " + $(if ($ApiKey) { "set, $($ApiKey.Length) chars" } else { '(none)' }))
foreach ($e in 'HTTPS_PROXY', 'HTTP_PROXY', 'NO_PROXY', 'https_proxy', 'http_proxy', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS') {
  $v = [Environment]::GetEnvironmentVariable($e)
  if ($v) { Say "env        : $e=$(Mask $v)" }
}

# ---------------------------------------------------------------- diagnostics

Say ''
Say '--- diagnostics ---'
$sysProxy = $null
try {
  $wp = [System.Net.WebRequest]::GetSystemWebProxy()
  $wp.Credentials = [System.Net.CredentialCache]::DefaultCredentials
  if ($wp.IsBypassed($uri)) { Say "system proxy: none for $TargetHost (bypassed or not configured)" }
  else {
    $pu = $wp.GetProxy($uri)
    if ($pu -and $pu.Host -ne $TargetHost) { $sysProxy = $pu; Say "system proxy: $(Mask $pu.AbsoluteUri)  <- the browser/PowerShell use this; Java does NOT unless -Djava.net.useSystemProxies=true" }
    else { Say "system proxy: none for $TargetHost" }
  }
} catch { Say "system proxy: lookup failed: $($_.Exception.Message)" }

try {
  $winhttp = (& netsh winhttp show proxy 2>&1 | Out-String).Trim() -replace '\s+', ' '
  Say "winhttp     : $(Clip $winhttp 160)"
} catch { }

try {
  $addrs = [System.Net.Dns]::GetHostAddresses($TargetHost) | ForEach-Object { $_.IPAddressToString }
  Say "dns         : $TargetHost -> $($addrs -join ', ')"
} catch { Say "dns         : FAILED for $TargetHost ($($_.Exception.Message)); a proxy may be required to resolve it" 'Yellow' }

$direct = $false
try {
  $tcp = New-Object System.Net.Sockets.TcpClient
  $direct = $tcp.ConnectAsync($TargetHost, $TargetPort).Wait(6000) -and $tcp.Connected
  $tcp.Close()
} catch { }
if ($direct) { Say "direct tcp  : ${TargetHost}:$TargetPort reachable without a proxy" }
else { Say "direct tcp  : ${TargetHost}:$TargetPort NOT reachable directly -> outbound traffic must use a proxy" 'Yellow' }

$script:seenCert = $null
if ($direct -and $uri.Scheme -eq 'https') {
  try {
    $tcp = New-Object System.Net.Sockets.TcpClient($TargetHost, $TargetPort)
    $cb = [System.Net.Security.RemoteCertificateValidationCallback] { param($s, $c, $ch, $e) $script:seenCert = $c; $true }
    $ssl = New-Object System.Net.Security.SslStream($tcp.GetStream(), $false, $cb)
    $ssl.AuthenticateAsClient($TargetHost)
    $x = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($script:seenCert)
    Say "tls cert    : subject=$($x.Subject)  issuer=$($x.Issuer)"
    Say '              (an issuer that is your employer / a security vendor instead of Google/Let''s Encrypt/Cloudflare = TLS inspection; Java needs that CA)'
    $ssl.Dispose(); $tcp.Close()
  } catch { Say "tls cert    : handshake failed: $($_.Exception.Message)" 'Yellow' }
}

# ---------------------------------------------------------------- request senders
# Every sender takes ($method, $url, $headers, $body) and returns @{ Status; Body; Error }.

function Get-ErrResult($e) {
  $status = 0; $body = ''
  $resp = $e.Exception.Response
  if ($resp) {
    try { $status = [int]$resp.StatusCode } catch { }
    if ($e.ErrorDetails -and $e.ErrorDetails.Message) { $body = $e.ErrorDetails.Message }
    else { try { $body = (New-Object System.IO.StreamReader($resp.GetResponseStream())).ReadToEnd() } catch { } }
  }
  $msg = $e.Exception.Message
  $inner = $e.Exception.InnerException
  while ($inner) { $msg += ' | ' + $inner.Message; $inner = $inner.InnerException }
  @{ Status = $status; Body = $body; Error = $msg }
}

$sendIrm = {
  param($m, $u, $h, $b)
  try {
    $p = @{ Uri = $u; Method = $m; Headers = $h; TimeoutSec = 60 }
    if ($b) { $p.Body = $b; $p.ContentType = 'application/json' }
    $r = Invoke-RestMethod @p
    $txt = if ($r -is [string]) { $r } else { ConvertTo-Json $r -Depth 20 -Compress }
    @{ Status = 200; Body = $txt; Error = $null }
  } catch { Get-ErrResult $_ }
}

$sendIwr = {
  param($m, $u, $h, $b)
  try {
    $p = @{ Uri = $u; Method = $m; Headers = $h; TimeoutSec = 60; UseBasicParsing = $true }
    if ($b) { $p.Body = $b; $p.ContentType = 'application/json' }
    $r = Invoke-WebRequest @p
    @{ Status = [int]$r.StatusCode; Body = [string]$r.Content; Error = $null }
  } catch { Get-ErrResult $_ }
}

function New-CurlSender([string[]]$extra) {
  {
    param($m, $u, $h, $b)
    $tmp = @()
    try {
      $a = @('-sS', '-m', '60', '-X', $m) + $extra
      $lines = @()
      if ($h) { foreach ($k in $h.Keys) { $lines += "${k}: $($h[$k])" } }
      if ($b) {
        $lines += 'Content-Type: application/json'
        $bf = [System.IO.Path]::GetTempFileName(); $tmp += $bf
        [System.IO.File]::WriteAllText($bf, $b, (New-Object System.Text.UTF8Encoding $false))
        $a += @('--data-binary', "@$bf")
      }
      if ($lines.Count -gt 0) {
        $hf = [System.IO.Path]::GetTempFileName(); $tmp += $hf
        [System.IO.File]::WriteAllText($hf, (($lines -join "`n") + "`n"), (New-Object System.Text.UTF8Encoding $false))
        $a += @('-H', "@$hf")     # headers from a file: the key never shows up in the process list
      }
      $a += @('-w', '\nHTTPSTATUS:%{http_code}', $u)
      $raw = (& curl.exe @a 2>&1 | ForEach-Object { "$_" }) -join "`n"
      $mm = [regex]::Match($raw, '(?s)^(.*)\nHTTPSTATUS:(\d+)\s*$')
      if ($mm.Success -and [int]$mm.Groups[2].Value -gt 0) { @{ Status = [int]$mm.Groups[2].Value; Body = $mm.Groups[1].Value; Error = $null } }
      else { @{ Status = 0; Body = ''; Error = "curl exit $LASTEXITCODE : $raw" } }
    } finally { foreach ($f in $tmp) { Remove-Item $f -ErrorAction SilentlyContinue } }
  }.GetNewClosure()
}

# ---------------------------------------------------------------- test runner

$rows = New-Object System.Collections.ArrayList

function Get-Hint($r) {
  $t = "$($r.Error) $($r.Body)"
  if ($r.Status -eq 401) { return '<- reachable, API key rejected/missing' }
  if ($r.Status -eq 407) { return '<- proxy requires authentication' }
  if ($r.Status -eq 403) { return '<- blocked by proxy/WAF/Cloudflare Access' }
  if ($r.Status -in 502, 503, 504) { return '<- gateway reached but upstream (tunnel/litellm/ollama) failed' }
  if ($t -match 'CRYPT_E_NO_REVOCATION_CHECK|0x80092012|revocation') { return '<- certificate revocation check blocked: add --ssl-no-revoke' }
  if ($t -match 'UNTRUSTED_ROOT|trust relationship|PKIX|certificate') { return '<- TLS trust problem: TLS inspection / CA missing' }
  if ($t -match 'resolve|name or service|No such host') { return '<- DNS failed: a proxy is probably required' }
  if ($t -match 'timed out|timeout') { return '<- cannot connect directly: traffic likely must use a proxy' }
  if ($t -match 'closed|reset|EOF') { return '<- connection dropped: proxy/IDS interfering' }
  ''
}

function Get-Chat([string]$body) { try { (ConvertFrom-Json $body).choices[0].message.content } catch { $null } }

function Invoke-One($name, $test, $send, $method, $url, $headers, $body, [scriptblock]$check, [scriptblock]$say) {
  $sw = [System.Diagnostics.Stopwatch]::StartNew()
  $r = $null
  try { $r = & $send $method $url $headers $body } catch { $r = @{ Status = 0; Body = ''; Error = $_.Exception.Message } }
  $sw.Stop()
  $ok = $false
  try { $ok = [bool](& $check $r) } catch { }
  if ($ok) { $status = 'OK'; $detail = (& $say $r) }
  else {
    $status = 'FAIL'
    $what = if ($r.Status) { "HTTP $($r.Status) $(Clip $r.Body 120)" } else { Clip $r.Error 200 }
    $detail = "$what $(Get-Hint $r)"
  }
  $line = '    {0,-10} {1,-4} {2,6} ms  {3}' -f $test, $status, $sw.ElapsedMilliseconds, $detail
  Say $line $(if ($ok) { 'Green' } else { 'Red' })
  [void]$rows.Add([pscustomobject]@{ Variant = $name; Test = $test; Status = $status; Ms = $sw.ElapsedMilliseconds; Detail = $detail })
  $ok
}

function Invoke-Variant($name, $desc, $send) {
  Say ''
  Say ">>> $name - $desc"
  $auth = @{}
  if ($ApiKey) { $auth['Authorization'] = "Bearer $ApiKey" }
  $live = Invoke-One $name 'liveliness' $send 'GET' "$Origin/health/liveliness" @{} $null { param($r) $r.Status -eq 200 } { 'HTTP 200' }
  if (-not $live) {
    foreach ($t in 'models', 'chat', 'stream') { [void]$rows.Add([pscustomobject]@{ Variant = $name; Test = $t; Status = 'SKIP'; Ms = 0; Detail = 'not reachable' }) }
    Say '    (skipping the rest: not reachable)'
    return
  }
  [void](Invoke-One $name 'models' $send 'GET' "$BaseUrl/models" $auth $null { param($r) $r.Status -eq 200 -and $r.Body.Contains($Model) } { "lists model '$Model'" })
  $chat = ConvertTo-Json @{ model = $Model; max_tokens = 32; messages = @(@{ role = 'user'; content = 'Reply with the single word: pong' }) } -Depth 5 -Compress
  [void](Invoke-One $name 'chat' $send 'POST' "$BaseUrl/chat/completions" $auth $chat { param($r) $r.Status -eq 200 -and (Get-Chat $r.Body) } { "reply: '$(Clip (Get-Chat $r.Body) 60)'" })
  if ($NoStream) { [void]$rows.Add([pscustomobject]@{ Variant = $name; Test = 'stream'; Status = 'SKIP'; Ms = 0; Detail = '-NoStream' }); return }
  $sbody = ConvertTo-Json @{ model = $Model; stream = $true; max_tokens = 32; messages = @(@{ role = 'user'; content = 'Count 1 to 5' }) } -Depth 5 -Compress
  [void](Invoke-One $name 'stream' $send 'POST' "$BaseUrl/chat/completions" $auth $sbody { param($r) $r.Status -eq 200 -and $r.Body -match 'data:' -and $r.Body -match '\[DONE\]' } { 'SSE events received, reached [DONE]' })
}

# ---------------------------------------------------------------- variants

Say ''
Say '--- PowerShell / curl variants ---'
Invoke-Variant 'Invoke-RestMethod' 'PowerShell native (.NET stack, uses system proxy + Windows cert store)' $sendIrm
Invoke-Variant 'Invoke-WebRequest' 'PowerShell native, raw response' $sendIwr

if (Get-Command curl.exe -ErrorAction SilentlyContinue) {
  Say ''
  Say ("curl.exe    : " + ((& curl.exe --version 2>&1 | Select-Object -First 1) -join ' '))
  Invoke-Variant 'curl.exe'                 'plain curl.exe (Schannel, no system proxy)' (New-CurlSender @())
  Invoke-Variant 'curl.exe --ssl-no-revoke' 'skips the certificate revocation check that corporate networks often block' (New-CurlSender @('--ssl-no-revoke'))
  Invoke-Variant 'curl.exe --http1.1'       'revocation off + HTTP/1.1 only' (New-CurlSender @('--ssl-no-revoke', '--http1.1'))
  Invoke-Variant 'curl.exe -k'              'INSECURE diagnostic: no certificate verification at all' (New-CurlSender @('-k'))
  if ($sysProxy) {
    Invoke-Variant 'curl.exe via sys proxy' "explicit system proxy $(Mask $sysProxy.AbsoluteUri) with integrated (Negotiate) auth" `
      (New-CurlSender @('--ssl-no-revoke', '-x', $sysProxy.AbsoluteUri, '--proxy-negotiate', '-U', ':'))
  }
} else { Say 'curl.exe not found: skipping curl variants' 'Yellow' }

# ---------------------------------------------------------------- summary

Say ''
Say '=== SUMMARY (PowerShell side) ==='
$byVariant = $rows | Group-Object Variant
$table = foreach ($g in $byVariant) {
  $o = [ordered]@{ variant = $g.Name }
  foreach ($t in 'liveliness', 'models', 'chat', 'stream') {
    $r = $g.Group | Where-Object { $_.Test -eq $t } | Select-Object -First 1
    $o[$t] = if ($r) { $r.Status } else { '-' }
  }
  [pscustomobject]$o
}
($table | Format-Table -AutoSize | Out-String).TrimEnd() -split "`r?`n" | ForEach-Object { Say $_ }
Say ''
Say '=== FIRST FAILURE PER VARIANT ==='
foreach ($g in $byVariant) {
  $f = $g.Group | Where-Object { $_.Status -eq 'FAIL' } | Select-Object -First 1
  if ($f) { Say ('{0,-26} {1,-10} {2}' -f $g.Name, $f.Test, $f.Detail) }
}
Say ''
Say '=== READING THIS ==='
Say '  * Invoke-RestMethod OK but curl.exe FAIL  -> Windows TLS stack / proxy settings work; curl just lacks them (--ssl-no-revoke, or the system proxy).'
Say '  * Both fail                                -> network or Cloudflare problem independent of the client.'
Say '  * "system proxy:" line above is set        -> Java will not use it by default; see which Java variant (sys-proxy / win-root) goes green below.'
Say '  * tls cert issuer is not a public CA       -> TLS inspection: Java needs -Djavax.net.ssl.trustStoreType=Windows-ROOT (variant win-root).'
$report | Set-Content -Encoding UTF8 $ReportFile
Say ''
Say "(report saved to $ReportFile; it contains no API key)"

# ---------------------------------------------------------------- Java matrix

if ($SkipJava) { exit 0 }
$java = Get-Command java -ErrorAction SilentlyContinue
$javaSrc = Join-Path $PSScriptRoot 'HttpProbe.java'
if (-not $java) { Write-Host "`njava not found on PATH: skipping the JVM matrix (needs JDK 21+)." -ForegroundColor Yellow; exit 0 }
Write-Host "`n=================== JVM matrix (HttpProbe.java) ===================" -ForegroundColor Cyan
$env:PROBE_API_KEY = $ApiKey        # passed via environment so the key is not on the command line
$jargs = @($javaSrc, '--self', $javaSrc, '--base-url', $BaseUrl, '--model', $Model, '--out', (Join-Path (Get-Location) 'http-probe-report-java.txt'))
if ($NoStream) { $jargs += '--no-stream' }
& java @jargs
$env:PROBE_API_KEY = $null
