# nettest: find which HTTP setup reaches the gateway

Temporary diagnostics (branch `test/http-probe`) for "Invoke-RestMethod works, curl / Java do not".
Reads `provider.baseUrl / apiKey / model` from `opencode.json` (`{env:VAR}` works), never prints the key.

## Windows (PowerShell 5.1 or 7, JDK 21 on PATH)

```powershell
$env:OPENAI_API_KEY = "sk-..."
.\scripts\nettest\Test-HttpProbe.ps1 -ConfigPath .\opencode.json     # diagnostics + PS/curl variants + Java matrix
.\scripts\nettest\Test-HttpProbe.ps1 -ConfigPath .\opencode.json -SkipJava
```

## Java only (any OS, no build step)

```
java scripts/nettest/HttpProbe.java --config opencode.json          # all variants, one JVM each
java scripts/nettest/HttpProbe.java --config opencode.json --only app-default,sys-proxy,win-root
java scripts/nettest/HttpProbe.java --list
```

Each variant runs liveliness, models, chat and streaming chat. Variants go from "exactly what
`effect4j.JdkHttpClient` does today" to progressively more invasive; the RECOMMENDATION block names the
first one that passes everything and the change it implies. Variants named `trust-all` disable
certificate checking: they only tell you *why* something fails.

Reports: `http-probe-report-powershell.txt`, `http-probe-report-java.txt` (safe to paste back).
