# opencode-java

A **Java port of [OpenCode](https://github.com/anomalyco/opencode)** for machines where the
only permitted runtime is **Java (OpenJDK 21+)**: no Node, no Bun, no native binaries.
It runs a local coding agent from a terminal against any OpenAI-compatible endpoint
(Ollama, vLLM, LM Studio, a corporate proxy ...), with file/shell tools and **Skills**.

## Layout

| Path | Purpose |
|------|---------|
| `opencode/` | git submodule: upstream OpenCode (read-only reference) |
| `effect4j/` | Effect-TS-for-Java shim on virtual threads + OpenAI-compatible SSE client |
| `packages/{schema,util,ai,core}` | Port mirroring `opencode/packages/*` path-for-path |
| `packages/cli` | The CLI (`opencode.cli.Main`) |
| `packages/tools` | Java-native tools (read/write/edit/grep/glob/shell/skill), config and skill scanning; no upstream counterpart |
| `examples/` | Sample `opencode.json` and a sample skill |
| `scripts/` | `fetch-deps.sh`, `ci.sh`, `run.sh`, `package.sh` (Linux/macOS) |
| `scripts/windows/` | PowerShell equivalents: `fetch-deps.ps1`, `ci.ps1`, `run.ps1`, `package.ps1` |
| `port/`, `PORT_STATUS.md` | Port manifests and per-file status |

## Corporate networks (proxy / TLS inspection)

On startup the CLI turns on `java.net.useSystemProxies` (so the OS proxy settings are used, like a browser) and, on
Windows, uses the Windows certificate store as the trust store (`Windows-ROOT`) so TLS-inspecting proxies such as
Zscaler work. Certificate verification stays on. Explicit `-Dhttps.proxyHost`, `-Djavax.net.ssl.trustStore` or
`-Djava.net.useSystemProxies` settings win; disable all of it with `-Dopencode.net.defaults=false` or
`OPENCODE_NET_DEFAULTS=false`. See `effect4j/src/effect4j/NetDefaults.java`.

## Option A: build inside the devcontainer (dev machine)

```bash
git clone --recurse-submodules <repo> && cd <repo>
podman build -t opencode-java-dev .devcontainer      # or open the folder in VS Code "Reopen in Container"
podman run --rm -it --userns=keep-id -v "$PWD":/work:z -w /work opencode-java-dev bash scripts/ci.sh   # compile + all tests
```

`scripts/fetch-deps.sh` downloads the jars (jackson, snakeyaml, junit, assertj) into `libs/`
on first use. These are the only third-party dependencies; there is no Gradle/Maven.

## Option B: build a portable bundle, run on a Java-only machine

On a machine with JDK 21 (or in the container):

```bash
bash scripts/package.sh          # -> dist/opencode.jar, dist/lib/*.jar, dist/opencode
```

Copy `dist/` to the target machine (needs only `java` 21 on PATH) and run:

```bash
dist/opencode --dir /path/to/project
# or: java -cp "dist/opencode.jar:dist/lib/*" opencode.cli.Main --dir .
```

### Building on Windows

Needs only JDK 21 (`java`, `javac`, `jar` on PATH) and PowerShell 5.1+; no bash. The scripts in `scripts/windows/`
mirror the Linux ones in `scripts/`:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\windows\package.ps1   # -> dist\opencode.jar, dist\lib\*.jar, dist\opencode.cmd
dist\opencode.cmd --dir C:\path\to\project
```

Also: `fetch-deps.ps1`, `run.ps1` (run from source), `ci.ps1` (compile + all tests). `package.sh` on Linux also emits
`dist/opencode.cmd`, so a bundle built on either OS runs on both.

Without the bundle, from the repo: `bash scripts/run.sh --dir . -p "hello"` (compiles to `out/` on first run).

## Configuration

JSONC config, layered (later wins): `~/.config/opencode/opencode.json[c]`, then
`<project>/opencode.json[c]`, then `--config <file>`. `{env:VAR}` and `{file:path}` are substituted.
See `examples/opencode.json`:

```jsonc
{
  "provider": { "baseUrl": "http://localhost:11434/v1", "apiKey": "{env:OPENAI_API_KEY}", "model": "qwen2.5-coder:7b" },
  "maxSteps": 20,
  "systemPrompt": "optional override",
  "skills": { "paths": ["~/my-skills"] }
}
```

`baseUrl` is required. `apiKey` may be omitted for local servers.

## Running

```
opencode [--dir <path>] [--config <file>] [--model <id>] [-p <prompt>]
```

* `-p "..."`: one-shot; without it you get a REPL (`/skills` lists skills, `/exit` quits).
* Built-in tools: read, search, shell, and the `skill` tool.

## Skills

A skill is a folder containing `SKILL.md` with YAML frontmatter (`name`, `description`).
Scanned roots: `<project>/.opencode/skill[s]`, `<project>/.claude/skills`,
`~/.config/opencode/skill[s]`, `~/.claude/skills`, plus `skills.paths` from config.

Try it with the bundled example:

```bash
cd examples && ../scripts/run.sh --dir . -p "Greet me using the greet skill"
# in the REPL, /skills should list `greet`
```

## Tests

`bash scripts/ci.sh` compiles everything and runs JUnit via the console launcher.
CLI + skills smoke tests: `opencode.cli.MainTest`, `opencode.tools.SkillTest`,
`opencode.tools.SkillToolTest` (local fake server, no external network).

## Port coverage

Ported = an upstream source file has a same-path Java file (some are stubs for runtime-specific or
third-party code). Details: `port/COVERAGE.md`; plan: `port/TODO.md`.

| package | upstream src | ported | tests run and passing | tests disabled |
|---|---|---|---|---|
| schema | 114 | 84 (73%) | 8 | 0 |
| util | 65 | 34 (52%) | 194 | 5 |
| ai | 292 | 94 (32%) | 182 | 700 |
| core | 594 | 92 (15%) | 1330 | 67 |

Also: effect4j 273, tools 42, cli 4 passing.

The CLI runs on the faithful `ai` port (loop, tool runtime, OpenAI-compatible provider). Most `ai` protocol
tests are disabled because their HTTP-recording harness is not ported, so that code is only exercised where
the CLI uses it. The CLI has been tested against a fake server, not a live model. Not ported: TUI/UI, server,
sqlite sessions, MCP, LSP, plugins, native bindings.
