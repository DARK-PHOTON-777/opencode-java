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
| `examples/` | Sample `opencode.json` and a sample skill |
| `scripts/` | `fetch-deps.sh`, `ci.sh`, `run.sh`, `package.sh` |
| `port/`, `PORT_STATUS.md` | Port manifests and per-file status |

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
CLI + skills smoke tests: `opencode.cli.MainTest`, `opencode.core.SkillTest`,
`opencode.core.tool.SkillToolTest` (mock model, no network).

## Port coverage

See **PORT_STATUS.md** for per-file status. Summary (Java src files vs upstream src files):

| package | upstream src | Java src | upstream tests | Java tests |
|---|---|---|---|---|
| schema | 114 | 84 (73%) | 21 | 2 |
| util | 48 | 33 (68%) | 23 | 19 |
| ai | 292 | 14 (4%) | 176 | 2 |
| core | 594 | 93 (15%) | 417 | 39 |

The CLI path (config -> OpenAI-compatible client -> tool loop -> skills) uses the earlier
reduced ports (`Loop`, `Tool`, `Config`, `Skill*`, `core/tool/*`). The remaining faithful
ports are not on that path and are deliberately skipped for the Java-only CLI goal: TUI/UI,
server/HTTP API, sqlite session persistence, MCP, LSP, plugins, native bindings (bun/workerd).
