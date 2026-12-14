# m13: glob and grep tools, ripgrep without a binary (search)

Build: devcontainer, explicit javac file list (all `effect4j/src effect4j/test packages/*/src` plus the search test files).
Result: **30 runtime tests, 28 passing, 2 disabled, 0 failing**.
- `RipgrepTest` 13/13 (source-level 11, upstream `ripgrep.test.ts` has 11 declarations, 13 runtime cases)
- `ToolSearchTest` 15/16 run, 1 disabled (upstream `tool-search.test.ts`: 12 declarations, 16 runtime cases)
- `ToolSearchTargetEnvironmentTest` 0/1 run, 1 disabled (upstream `tool-search-target-environment.test.ts`: 1)

Nothing committed. `scripts/ci.sh` not run. `packages/tools`, `packages/cli`, `packages/ai`, `effect4j` untouched.
`packages/core/src/Permission.java` shows as modified in git, but that edit is from another agent; this batch did not change it.

## Source files

`<upstream path> | <java path> | status | notes`

core/src/tool/plugin/glob.ts | packages/core/src/tool/plugin/Glob.java | done | see D1-D4, D9
core/src/tool/plugin/grep.ts | packages/core/src/tool/plugin/Grep.java | done | see D1-D4, D10
core/src/ripgrep.ts | packages/core/src/Ripgrep.java | partial | pure-Java backend replaces the rg process; see D11-D22. `node`, binary lookup, spawner and abort signal not ported
core/src/tool/search.ts | packages/core/src/tool/Search.java | partial | `available` always passes (D8), `bounded` timeout not enforced (D7); FileSystem constants here (D6)
core/src/filesystem/search.ts | not ported | skip:not called by glob/grep | FileSystemSearch (fff, fuzzysort, Ripgrep.find through the location index) is a separate caller of Ripgrep.find; its test file is not ported either
core/src/ripgrep/binary.ts | (existing packages/core/src/ripgrep/Binary.java) | not touched | used only for `verify` in the ripgrep test

## Stand-ins and existing shims reused

No new stand-in interfaces. Reused from the pilot and earlier work:
- `FileAccess.Service`, `FileAccess.Target`, `FileAccess.Environment(files)`, `FileAccess.Invocation`.
- `Permission.Service`, `Permission.AssertInput`, `Permission.BlockedError` (via `Runtime.settleError`).
- `plugin/Context` (`tool().transform(editor -> editor.add(tool, options))`, `Options(false, null)`).
- `tool/Runtime`: `Failure`, `toolFailure`, `settleError`, `findSettlement`.
- `environment/Files`: `typeFollowing`, `exists`, `Files_` (list, read, stat, realpath).
- `schema/Filesystem`: `Entry`, `Match`, `Submatch` records.
- `util/TextBoundary`: `head`, `tail` for the line preview.
- Test backend: `packages/core/test/SearchFiles.java` (new, test only): a real-disk `Files_` implementing list, read, stat, realpath; the rest die.

Stand-ins local to this batch (narrow, not ported modules):
- Location: a `String location` directory parameter (upstream `Location.Service`).
- Config (`tool_output.max_bytes`): `Supplier<Integer>` on `Grep.plugin`/`Grep.tool` (null means the default).
- `ToolOutput.MAX_BYTES` (core/src/tool-output.ts): `Grep.DEFAULT_MAX_BYTES = 50 * 1024`.
- FileSystem constants (core/src/filesystem.ts): `Search.DEFAULT_SEARCH_LIMIT = 100`, `Search.DEFAULT_SEARCH_TIMEOUT_MS = 30_000`.
- Tool result: `Search.Result(output, content, metadata)` stands for upstream's `{ output, content, metadata }`.

## Tests

test/ripgrep.test.ts | packages/core/test/RipgrepTest.java | done (13/13, 0 disabled; 11 source-level methods)
test/tool-search.test.ts | packages/core/test/ToolSearchTest.java | partial(1 disabled; 15/16 run; 12 source-level methods)
test/tool-search-target-environment.test.ts | packages/core/test/ToolSearchTargetEnvironmentTest.java | partial(1 disabled)
test/filesystem/search.test.ts | not ported | skip:tests FileSystemSearch, not glob/grep (13 cases)

Disabled cases and their reasons (exact):
- ToolSearchTest "rejects an empty grep pattern": `needs: opencode/packages/core/src/tool/runtime.ts (tool argument decoding and the 'Invalid arguments' message)`.
- ToolSearchTargetEnvironmentTest "refuse a target in another environment...": `needs: opencode/packages/core/src/environment/index.ts (environment layers, spawners and the core/test/fixture/target-environment.ts fixture)`.

Source-level count versus upstream (`test(`/`it(`/`it.live(` declarations): ripgrep 11 = 11, tool-search 12 = 12, target-environment 1 = 1. The two loop-generated groups (glob hidden/limit, malformed glob, missing path) are `@TestFactory` methods, one per upstream declaration, with one dynamic test per runtime case.

## Differences from upstream

D1 Tool boundary. `Glob.tool`/`Grep.tool` return `opencode.ai.Tool` whose executor returns only the entries or matches (`output`). The model text (`content`) and `metadata` exist only in the `Search.Result` from `execute`, which the tests read. This is the same gap as the write/edit pilot (D1).
D2 No registry. Upstream tests call `executeTool` through `Tool.node` and the plugin layers. `ToolSearchTest.search` calls `Glob.execute`/`Grep.execute` directly; `settle` shapes the result as upstream's `executeTool` does (`status`, `output`, `content: [{type:"text"}]`, `metadata`, and `error: {type, message}` with `permission.rejected` vs `tool.execution`).
D3 Input decoding. `Glob.Input.from`/`Grep.Input.from` cast fields without validation. Upstream's Effect Schema also rejects an empty grep pattern (`minLength: 1`) before execution; here only the JSON Schema says so. Hence the disabled case.
D4 JSON Schemas are hand-written maps with the same property descriptions and `required`/`additionalProperties`. Upstream's generated schema text (for example `limit`'s exact constraint form and the Entry/Match identifiers) was not compared byte for byte. Descriptions are verbatim.
D5 `Glob` and `Grep` plugin options: `{codemode: false}` with no `permission` key, as upstream (`Context.Options(Boolean.FALSE, null)`).
D6 FileSystem constants live in `tool/Search.java` (see stand-ins above).
D7 `ToolSearch.bounded` runs the search for `limit + 1` and keeps `limit` as upstream does, but the 30-second timeout and its `Search timed out` failure are not enforced: the Java search is synchronous and in-process, with no process to abort.
D8 `ToolSearch.available` always succeeds. Upstream fails when `environment.rg` is absent. The Java backend walks any `Files_` backend, so the check has no meaning here; the message `Search is not available on <id> yet.` is not produced.
D9 Permission metadata: upstream spreads `Permission.invocation(context)` and passes `root`, `path`, `hidden`, `limit` (glob) and `root`, `path`, `include`, `literal`, `caseSensitive`, `limit` (grep). Java omits keys that upstream leaves `undefined`, and passes the same request through `Permission.request`.
D10 Grep output budget: `render` is a line-for-line port (byte budget, per-file headers, `note`, notice). A null `tool_output.max_bytes` uses 50 KiB.
D11 Ripgrep service shape. Upstream `Ripgrep.Service` takes an `Environment.Interface` (with `rg`, `spawner`, `files`, `id`). Java takes `FileAccess.Environment` (`files` only). There is no `rg` lookup, no spawner, no abort signal.
D12 Ordering. rg walks in parallel with unspecified order. Java returns entries in a deterministic depth-first order with names sorted within each directory. Upstream tests compare sorted or contained values, so they are unaffected.
D13 `find` calls `onEntry` after the walk, for the first `limit` rows, instead of while streaming. The calls and their order are the same; the timing is not.
D14 Ignore files. Java reads `.ignore` and `.rgignore` in the search root, its ancestors and each directory on the way down; `.gitignore` is read only when a `.git` entry exists in the search root or an ancestor, and only up to that git root. Upstream rg does the same in outline. Not read: global excludes (`core.excludesFile`), `.git/info/exclude`, `--no-ignore-*` flags, and nested git repositories' own rules. Within a directory `.ignore` and `.rgignore` override `.gitignore`; across directories the nearest rule wins (last match).
D15 Overrides (rg `--glob`). A positive glob whitelists a file or directory even when it is hidden or ignored; a negative glob (`!`) excludes it; when a positive glob exists, unmatched files are excluded and unmatched directories are still descended. The last matching glob wins, in argument order. This matches rg's override semantics as used by the upstream arguments.
D16 Hidden files: names starting with `.` are skipped unless `hidden` (glob), always searched in grep (`--hidden`), and skipped in find (no flag), as in upstream.
D17 Glob syntax is a small globset-style translator in `Ripgrep.globToRegex` (`*` and `?` stop at `/`, `**` spans directories, `[...]` classes, `{a,b}` alternates, `\` escapes). Slash-free globs match at any depth. Error reasons implemented: `unclosed character class; missing ']'`, `invalid range; 'a' > 'b'`, `unclosed alternate group; missing '}' (maybe escape '{' with '[{]')`. Other rg glob errors are not reproduced. Invalid globs in ignore files are skipped silently (rg reports them on stderr and continues).
D18 Regex syntax: Java `Pattern` (with `UNICODE_CHARACTER_CLASS`) stands in for Rust's regex. Syntax Rust accepts and Java does not (and the reverse) differs. The invalid-pattern message is rg-shaped (`regex parse error:` block, then `error: <reason>`), with the reason taken from Java's description and lower-cased first letter, so the wording of other errors can differ.
D19 Binary files: a file's bytes are searched up to (not including) the line that holds its first NUL byte. rg's binary detection is more involved.
D20 Byte offsets. `offset` is the byte offset of the line start, and `submatches` start/end are UTF-8 byte offsets of the decoded line. For lines that are not valid UTF-8, rg reports raw bytes; here U+FFFD counts as 3 bytes, so offsets can differ on such lines. The `text` (with U+FFFD replacement) matches upstream.
D21 Symlinks: not followed by default; symlinked files are skipped, as rg does. With `follow`, symlinked directories and files are followed, and a directory already visited by its real path is skipped (loop guard; needs `Files_.realpath`).
D22 Limits and truncation follow upstream: at most `limit` rows are returned from a call that found more, and matches are collected up to that bound before rendering. Upstream stops rg after `limit + 1` rows; here the walk stops once `limit + 1` rows exist.
D23 Preview: `preview` and `around` are line-for-line ports (2000 UTF-16 units, cut on whole characters with `TextBoundary`). Byte-to-unit conversion of the match offset uses prefix decoding instead of `TextEncoder.encodeInto`; same results for valid UTF-8.
D24 `InvalidGlobError extends Error` keeps the parent's tag `Ripgrep.Error` in upstream. Java `InvalidGlobError` is a separate record with the same tag; callers test by type.
D25 Git metadata: `git init -q` in the test is replaced by creating a `.git` directory. ripgrep only checks for the entry's presence, so the ignore behaviour is the same.
D26 Test backend: the tests run against `SearchFiles` (real disk) rather than the environment layers. The `FileAccess` fake in `ToolSearchTest.Fixture` applies external-directory approval with the same simplified rules as the pilot's fixture, and the directory scope is the directory itself (a file's scope is its parent), which matches the upstream expectations.
D27 Tests that use the Windows-only branch of the symlink case are not ported (Linux only; the upstream early return is kept as an `os.name` check).
D28 The `describe.skipIf(win32)` partial-results case runs on Linux (the only platform here).

## Shims and gaps found

- Tool executors cannot return `content` or `metadata` (D1); the model text for glob and grep only exists in `Search.Result`.
- Tool argument validation (D3): `minLength` for the grep pattern is not enforced at runtime, so that case stays disabled.
- No `Config` or `Location` services; both are parameters (stand-ins above).
- The pure-Java backend has no timeout (D7) and no spawner or environment-specific availability (D8, D11).
- `environment/index.ts` is needed for the target-environment case (disabled).
