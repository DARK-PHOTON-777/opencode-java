# Port status

Legend: `done` (ported + test green) · `stub` (compiles, not faithful) ·
`todo` (planned) · `skip:<reason>` (out of MVP scope).

Diff against upstream at any time: `diff -r opencode/packages packages`.

## Infrastructure (no upstream counterpart)
| File | Status |
|------|--------|
| `.devcontainer/` (JDK21 + bun + node + rg) | done |
| `scripts/ci.sh` (compile + test, one command) | done |
| `effect4j/` shim core (Exit/Tagged/Cause/Effect/Eff/Context/Layer/Option/Brand) | done (M0) — compiles `--release 21`, 5 smoke tests green |
| `effect4j/provider` OpenAI-compatible SSE chat client (Sse, ChatTypes, ProviderError, OpenAiChatClient) | done (M1) — mock-server tests green; live Ollama test opt-in via `OLLAMA_BASE_URL`/`OLLAMA_MODEL` |
| `effect4j` Schema (Schema.java + schema/) | done (F1) — 47 tests |
| `effect4j` Effect core v2 (Fiber, Scope, Layer memo, Cause reasons, Context.Service) | done (F2) — 90 tests |
| `effect4j` Deferred/Queue/PubSub/Semaphore/Ref/Duration/DateTime/Redacted/Data/Clock | done (F2b) — 49 tests |
| `effect4j` Stream (+ Sink) | done (F3) — 49 tests |
| `effect4j/test` bun:test harness (Expect, T.live/run, Tmp, Mock, FakeClock) | done (F4) — 24 tests |

Faithful-port plan: `port/CONVENTIONS.md`, tier manifest `port/tiers.json` (from `scripts/port-graph.py`).

## MVP vertical slice
| Upstream file | Java file | Status |
|---------------|-----------|--------|
| `packages/ai/src/loop.ts` | `packages/ai/src/Loop.java` | done (M2, reduced MVP on ChatTypes) |
| `packages/ai/src/tool-runtime.ts` | `packages/ai/src/ToolRuntime.java` | done (M2, reduced MVP on ChatTypes) |
| `packages/ai/src/tool.ts` | `packages/ai/src/Tool.java` | done (M2, reduced MVP on ChatTypes) |
| `packages/core/src/tool/read-filesystem.ts` | `packages/core/src/tool/ReadFilesystem.java` | done (M3; whole-file read, no media) |
| `packages/core/src/tool/runtime.ts` | `packages/core/src/tool/Runtime.java` | done (M3; builtins registry) |
| write/edit/grep/glob/bash (no 1:1 upstream file) | `WriteTool`, `EditTool`, `SearchTool`, `ShellTool` | done (M3) |
| `packages/core/src/skill.ts` | `packages/core/src/Skill.java` (+ `SkillScanner`, `tool/SkillTool`) | done (M4; reduced: no bus/permissions/MCP/URL sources) |
| config loader (slim) | `packages/core/src/Config.java` | done (M5; JSONC, 3-layer merge, {env:}/{file:}) |
| CLI entry + REPL | `packages/cli/src/Main.java` | done (M5; mock-server e2e green; real-model run pending) |

> Filename exceptions (Java identifier rules): upstream `kebab-case.ts` →
> `PascalCase.java` in the **same directory**. Recorded per row above.
