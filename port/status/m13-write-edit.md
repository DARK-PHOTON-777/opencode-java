# m13: write and edit tools (pilot)

Build: the command in the batch brief (devcontainer, explicit javac file list). Result: **35 tests, 35 passing, 0 disabled**
(`ToolWriteTest` 10/10, `ToolEditTest` 25/25). Test counts equal upstream `it.live` counts (tool-write 10, tool-edit 25).
Matchers were checked to fail on mismatches, and failures inside `T.live` propagate.
Nothing committed; `scripts/ci.sh` not run; `packages/tools`, `packages/cli`, `packages/ai`, `effect4j` untouched.

## Source files

`<upstream path> | <java path> | status | notes`

core/src/tool/plugin/write.ts | packages/core/src/tool/plugin/Write.java | done | see Differences D1-D4
core/src/tool/plugin/edit.ts | packages/core/src/tool/plugin/Edit.java | done | see Differences D1-D4, D7
core/src/tool/plugin/file-diff.ts | packages/core/src/tool/plugin/FileDiff.java | done | jsdiff re-implemented, see D5
core/src/file-write.ts | packages/core/src/FileWrite.java | done | Layer/node wiring omitted (D2)
core/src/file-mutation.ts | packages/core/src/FileMutation.java | done | Layer/node wiring omitted; TransactionLocks is a static table (D2)
core/src/tool/runtime.ts (toolFailure, settleError, findSettlement) | packages/core/src/tool/Runtime.java | partial | only the parts write/edit use; codecs, normalizeContent, effectiveName not ported
util/src/bom.ts | packages/util/src/Bom.java | partial | split/join/has/decodeBytes/syncBytes/encode ported; readFile/syncFile (Effect + FSUtil) not ported. New file outside this batch: may collide with a util batch

## Stand-ins (narrow interfaces, upstream names and shapes; dependency cycle, not ported)

- packages/core/src/FileAccess.java  (stands in for core/src/file-access.ts): `Invocation`, `Environment(files)`, `Target`, `Service{resolve, authorizeExternal, locate}`, `always()` (returns `*`), `key()` (absolute path only). Real symlink/approval-scope logic is NOT here.
- packages/core/src/Permission.java  (stands in for core/src/permission.ts): `AssertInput`, `BlockedError` (message `Permission denied: <action>`), `Service{assertPermission, allows}`, `request()`. `CorrectedError` omitted (not used by write/edit).
- packages/core/src/Formatter.java  (stands in for core/src/formatter.ts): `Service.file(target)` only.
- packages/core/src/Flag.java  (stands in for core/src/flag.ts): `Current(full_codemode)`, `Service.current()`.
- packages/core/src/plugin/Context.java  (stands in for the plugin host `Context`, which upstream lives in packages/plugin, not core): `tool().transform(editor -> editor.add(tool, options))`, `Options`, `Codemode`.
- Files backend: the existing packages/core/src/environment/Files.java is used as-is (not modified).
- Test fakes (nested `ToolWriteTest.Fixture`, reused by `ToolEditTest`): a real `java.nio` files backend that records reads/writes; a FileAccess fake (paths resolved against the Location, parents realpath'd, external paths approved as `external_directory` with the nearest `.git` directory as save scope); a Permission fake with `denyAction` and `readAllowed`; a Formatter fake. The fake's external approval rules are a simplified copy of FileAccess, so the external_directory tests check write/edit wiring against that copy, not the real FileAccess.

## Tests

core/test/tool-write.test.ts | packages/core/test/ToolWriteTest.java | done (10/10, 0 disabled)
core/test/tool-edit.test.ts | packages/core/test/ToolEditTest.java | done (25/25, 0 disabled)

Test-level deviations (titles and inputs unchanged; each is an assertion that depends on an unported layer):
- write "registers and creates...": checks the `write` definition (name, outputSchema) only; the `{name:"execute"}` codemode entry from the registry is not checked.
- edit "registers and replaces...": checks the `edit` definition only; the registry listing and the deny-rule filtered listing (`["execute"]`) are not checked.
- write "creates a new unformatted file...": the Effect tracer span assertions are dropped (effect4j has no Tracer). Reads and outcome are checked.
- edit "isolates returned metadata...": upstream's hook mutates `files[0].patch` in place. `FileDiff.Info` is an immutable record, so the hook is a no-op here and the assertions check that the returned diff is intact.
- The Windows early-return branches of the symlink tests are not ported (Linux only).

## Differences from upstream (all of them)

D1 Tool boundary and metadata. `Write.tool(...)` / `Edit.tool(...)` build `opencode.ai.Tool` values with the upstream names, descriptions and JSON schemas, but the `Tool.Executor` returns only the output string. The edit `metadata.files` diff is therefore not visible through the Tool API; tests read it from `Edit.execute(...)`'s `Result`. The Tool API also has no session id, so `tool(...)` takes a `Function<ToolCallContext, FileAccess.Invocation>`.
D2 No Effect services or layers. Upstream `yield* FileWrite.Service` etc. become constructor/method parameters (`Write.plugin(ctx, fileWrite, flags, invocation)`). `makeLocationNode`/`makeGlobalNode` wiring is omitted. The per-Location `KeyedMutex` and the host-wide `TransactionLocks` table are plain static/instance fields. Lock keys are absolute paths (upstream: `FileAccess.key({absolute, environment})`), which only matters with several environments.
D3 Input decoding and schemas. Upstream decodes input with Effect Schema (and the runtime builds the "Invalid arguments" message). Java `Input.from(Map)` casts fields without validation, and the JSON Schemas are hand-written maps: `additionalProperties:false`, `required`, the same descriptions. Effect's generated schema text was not compared byte-for-byte.
D4 Errors. Upstream `ToolFailure` carries a cause; Java `Runtime.Failure(message, error)` does, and `opencode.ai.Tool.ToolFailure` (no cause field) is built at the boundary from `settleError(...).message()`. `settleError` keeps the permission message. The `permission.rejected` / `tool.execution` type split is done by the test helper `ToolWriteTest.settle` and is not a runtime feature here.
D5 file-diff. The npm `diff` package is replaced by a Java implementation of its output: Myers line diff after trimming common prefix/suffix, 4 context lines (jsdiff default), removals before insertions in each change, the `Index:`/`====`/`---`/`+++` header and `\ No newline at end of file`. On ambiguous diffs the chosen equal lines can differ from jsdiff's. `whole()` (empty before/after) is a line-for-line port. `FileDiff.Info.more` is always null.
D6 JS semantics. Strings are UTF-16 in both (offsets identical). `trim`/`trimEnd`/`\s` use the JavaScript whitespace set (`jsTrim`, `JS_WS`). `split` keeps trailing empties (`split(s, -1)`). The `$` anchor is `\z`. Lone surrogates become U+FFFD when encoded (`Bom.encodeUtf8`, as TextEncoder does). Java's UTF-8 decoder may split invalid byte sequences differently from TextDecoder, so U+FFFD counts can differ on malformed input.
D7 Edit result shape. Upstream returns `{ output, metadata }`; Java `Edit.Result(output, metadata)`. Write returns `Write.Result(output)`; the `metadata` upstream never sets for write is absent.
D8 Whole-file reads. Upstream `files.read(target)` (no range) is Java `files.read(path, null)`; a non-null `Files.Range` is upstream `{offset, length}`. Callers outside this batch must follow that convention.
D9 Permission request object. Upstream spreads `Permission.invocation(context)` into the request; Java `Permission.request(invocation, action, resources, save, metadata)` builds an `AssertInput(sessionID, callID, ...)`.
D10 Package and naming. Classes are named after the upstream file (`Write`, `Edit`, `FileDiff`, `FileWrite`, `FileMutation`, `Runtime`). Upstream namespace exports (`WriteTool.Plugin`, `EditTool.Plugin`) become static methods `Write.plugin`, `Edit.plugin`. Java names for upstream camelCase functions are kept (`fileDiff`, `readText`, `readEditableText`, `readOptionalText`, `syncTextBom`, `toolFailure`).
D11 Tests. Flat JUnit classes (`@DisplayName` on the class for the upstream `describe`) instead of `@Nested`. The shared fixture is nested in `ToolWriteTest` because the build compiles only the named test classes. `Tmp.dir()` replaces `tmpdir()`/`withTempDir`.

## Shims / gaps found

- No Effect tracer in effect4j (write test span assertions dropped, see above).
- No JSON Schema generator for Effect schemas in packages/ai `Tool` (`toJsonSchema` throws), so the write/edit schemas are supplied as maps.
- `opencode.ai.Tool.Executor` cannot return tool metadata or a cause (D1, D4); the ai runtime would need a richer result to carry the edit diff.
