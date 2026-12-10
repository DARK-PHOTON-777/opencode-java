# TODO: functional local agent CLI (Java-only PC)

## Status
- Done: phase 1 (faithful `ai` loop + OpenAI-compatible provider, CLI wired to it); reduced Loop/Tool/ToolRuntime
  replaced; reduced config/skill/tool files moved to `packages/tools`; core leaf modules (part of phase 2).
- Next: try a live model; port the `ai` HTTP test harness (test/lib/http, recorded-test) to enable the disabled
  protocol tests; drop or finish the drizzle stubs; then phase 3 (db, excel, finddocs, ocr, plc).

Target use: a CLI chatbot automating plant/office tasks with a minimal tool set, configured only via `opencode.json`.
Regenerate numbers: `python3 scripts/port-coverage.py` (-> port/COVERAGE.md) and
`python3 scripts/port-coverage.py --needed <upstream roots>` (missing files in a dependency closure).

## Required capabilities
| # | Capability | Upstream basis | Plan |
|---|-----------|----------------|------|
| 1 | Chat loop + OpenAI-compatible provider, streaming, tool calls | ai/loop, tool, tool-runtime, provider-error, route/*, protocols/openai-compatible-chat (+openai-chat, shared) | Phase 1: faithful port (61 missing files, 14.6k lines) |
| 2 | View / edit / write / search files, grep, glob | core/tool/plugin/{read,write,edit,glob,grep,patch}, tool/search, ripgrep, filesystem | Phase 2 leaf modules faithful; tool plugins see "Blocked" |
| 3 | Shell / command line (DB CLI, OCR CLI, PLC CLI all run through it) | core/shell/*, tool/plugin/shell | Phase 2 shell/* leaves; Phase 3 wraps configured commands |
| 4 | Skills | core/skill, skill/discovery, skill/instructions | discovery faithful; skill.ts blocked |
| 5 | Config (JSONC, {env:}/{file:}) | core/config/*, v1/config/* | variable + v1 config leaves faithful |
| 6 | DATABASE tool: user-configured CLI (sqlplus/psql/sqlcmd/...) with named profiles, read-only default, row limit, timeout | none (new) | Phase 3 `packages/tools` |
| 7 | EXCEL tool: list sheets, read range, write cells (xlsx via JDK zip+XML, no POI) | none (new) | Phase 3 |
| 8 | FIND-DOCS tool: walk folders, filename/glob/extension/mtime filters, text grep in txt/pdf/docx | tool/search + ripgrep | Phase 3 on top of faithful search |
| 9 | OCR / extract: shell out to configured CLI (tesseract, ocrmypdf, pdftotext) with config-declared command template; JDK-only fallback = PDFs with text layer via core/Pdf.java | core/pdf | Phase 3; needs OCR binary on target PC (decision) |
| 10 | PLC tags + docs: read tags through a configured CLI/exe (e.g. vendor tool or OPC-UA CLI), search manuals/docs folder, skill that correlates tag state with sequence docs | none (new) | Phase 3 + a `plc-debug` skill |

## Phase 1: ai (batches m10-ai-00..07, port/m10-batches.json)
Replaces reduced `ai/Loop, Tool, ToolRuntime` and the `effect4j/provider` client used by `cli/Main`.
Out of scope (not reachable from loop closure beyond type imports): none, all 61 files in closure are ported; video/speech/transcription kept faithful but not exercised.

## Phase 2: core leaves (batches m10-core-00..03)
Files whose dependency closure stays outside the app-wide cycle: skill/discovery, config/variable, shell/result, ripgrep/binary,
git, file-retention, permission/policy, instructions/*, models-dev/v1, v1/config/*, environment/*, project/schema, kv, mime, ...

## Blocked: reduced files that cannot be faithfully replaced yet
Every tool plugin (read/write/edit/glob/grep/shell/skill), `core/config.ts`, `core/skill.ts`, `core/tool/runtime.ts`,
`core/permission.ts`, `core/shell.ts`, `core/filesystem.ts` sit inside ONE dependency cycle of 947 files / 152k lines
(session, db, plugin host, MCP, pty, ...). Faithful port = port the whole app.
Reduced files today: ai/{Loop,Tool,ToolRuntime}, core/{Config,Skill,SkillScanner}, core/tool/{Runtime,ReadFilesystem,SearchTool,ShellTool,SkillTool,EditTool,WriteTool}.
Decision: after Phase 1 the ai trio is removed. The core reduced files are moved out of the upstream-mirror tree into
`packages/tools` as explicitly Java-native, fully-tested tools (no pretending to be ports), unless the user wants the 947-file app ported.

## Phase 3: `packages/tools` (Java-native, new): db, excel, finddocs, ocr, plc, + Main wiring + tests + skills in examples/.
