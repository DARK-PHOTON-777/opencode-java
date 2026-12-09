# opencode-java

A minimal **Java port of [OpenCode](https://github.com/anomalyco/opencode)**, built to
run an OpenCode-style coding/automation agent on a locked-down machine whose only
permitted runtime is **Java** (OpenJDK 21+). No Node, no Bun, no native `.exe`.

## How this repo is organized

| Path | What it is |
|------|------------|
| `opencode/` | **git submodule** → upstream OpenCode, pinned to the latest stable release. Read-only reference; we diff against it to track progress. |
| `effect4j/` | A small **Effect-TS-for-Java shim** (built on Java 21 virtual threads) plus Java-only glue (provider transport, JSONC/YAML helpers) that has no upstream counterpart. |
| `packages/` | Our Java port. **Mirrors `opencode/packages/` path-for-path** so `diff -r opencode/packages packages` shows what is ported vs missing. |
| `.devcontainer/` | JDK 21 + bun + node + ripgrep, so we can build/test the port **and** run the real `opencode` as a parity oracle. |
| `scripts/` | Helper scripts (e.g. `fetch-deps.sh` downloads jars into `libs/`; we build with plain `javac`). |
| `PORT_STATUS.md` | Per-file progress manifest: `done` / `stub` / `skip` / `todo`. |

## Strategy

All Effect-TS semantics (typed error channel, resource scope, concurrency) live in
`effect4j`. Each upstream `.ts` file is transliterated into a Java file at the **same
path**, calling `effect4j` where the original calls `effect`. `Effect.gen` / `Effect.fn`
are modeled in **direct style on virtual threads**: a `yield* x` in TS becomes
`Eff.await(x)` in Java.

## Build & test (inside the devcontainer, no Gradle)

```bash
bash scripts/fetch-deps.sh                 # one-time: download jars into libs/
# compile a package:
javac -cp "libs/*:effect4j/src" -d out $(find effect4j/src -name '*.java')
# run tests (JUnit console standalone):
java -jar libs/junit-platform-console-standalone-1.11.3.jar \
     -cp "out:libs/*" --scan-classpath
```

## Workflow

Small commits; a branch per milestone gate (M0 shim, M1 provider, …), merged to `main`
once that gate compiles and its tests pass. See the plan for milestones.
