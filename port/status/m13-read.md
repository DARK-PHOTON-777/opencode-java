# m13: read tool (read.ts, read-filesystem.ts)

Build: the explicit-file javac command from the brief (devcontainer, all committed Java plus the new files).
Result: **77 tests run, 77 passing, 12 disabled** across the two read test classes. Write and edit still pass
alongside them (ToolWriteTest 10, ToolEditTest 25; 112 passing in one run).
Method counts equal the upstream `test(`/`it(`/`it.live(`/`it.effect(` counts: tool-read-filesystem 31, tool-read 41.
Nothing committed; `scripts/ci.sh` not run; `packages/tools`, `packages/cli`, `packages/ai`, `effect4j` untouched.

## Source files

`<upstream path> | <java path> | status | notes`

core/src/tool/read-filesystem.ts | packages/core/src/tool/ReadFilesystem.java | done | see D1, D4, D7, D8, D9, D10, D12
core/src/tool/plugin/read.ts | packages/core/src/tool/plugin/Read.java | partial | skill branch ported against narrow `Read.Skills` (no skill service); Code Mode registry not ported; image normalization not applied (D5, D6, D11)
core/src/mime.ts (detectMedia, audioVideo only) | packages/core/src/Mime.java | partial | new file, only what the read tool needs; `detect`, `essence`, base64 checks and `isTextual` not ported (D13)

## Stand-ins (narrow, additive)

- packages/core/src/FileAccess.java: `Environment(files, id)` with `LOCAL_ID = "local"` and a one-argument constructor kept; `Service.authorizeRead(path, context, siblingOf)` as a default method that throws, so existing fakes still compile.
- packages/core/src/plugin/Context.java: `Codemode(pinned, description, idempotent)` with the two-argument constructor kept (upstream `{ pinned, description, idempotent }`).
- Narrow interfaces nested in `Read` (not shared files): `Read.Deps`, `Read.Skills` (with `Address`, `Approval`, `LoadError`), `Read.Instructions`.

## Tests

core/test/tool-read-filesystem.test.ts | packages/core/test/ToolReadFilesystemTest.java | done (31 methods, 48 runtime tests, 0 disabled)
core/test/tool-read.test.ts | packages/core/test/ToolReadTest.java | partial (41 methods, 29 run, 12 disabled)

Disabled in tool-read.test.ts (exact reasons in the annotations):
- `needs: core/src/tool/runtime.ts`: "places read in Code Mode with full_codemode unless demoted to direct" (the registry snapshot and codemode catalog are not ported; only the two descriptions are checked).
- `needs: core/src/image.ts` (9): "preserves a PNG above the generic text limit as native media", "returns the original image when the resizer is unavailable", "drops undecodable image data from the outcome", "drops oversized images from the outcome when resizing is disabled", "resizes images to configured dimensions before returning media", "stores large opaque PNG screenshots as JPEG", "keeps fitting PNGs that are small, transparent, or smaller than their JPEG", "accepts PNG candidates at the exact base64 limit and skips them one byte below", "drops images that cannot fit max base64 bytes after resize attempts".
- `needs: core/src/session/model-request.ts`: "returns audio as native media that only reaches models accepting audio" (the `unsupportedParts` check is not ported).
- `needs: core/src/skill.ts`: "reads virtual skill:// files and directories from Skill.Service without external_directory approval".

## Differences from upstream (all of them)

D1 Tool boundary. `Read.tool(...)` builds the `opencode.ai.Tool` with the upstream name, descriptions and schemas, but its executor returns only the output map (the runtime's `Tool.Executor` carries no content or metadata). `Read.execute(...)` returns `Read.Result(output, content, metadata)`; tests use that.
D2 Services. Upstream `yield* access/permission/skills/sessionInstructions/environment/flags/discovery` become `Read.Deps` (narrow interfaces). `full_codemode` is a boolean argument of `Read.plugin`, not a Flag service. `Context.tool().transform(...)` is followed by `orDie()`, as upstream.
D3 Input and schemas. `Read.Input.from(Map)` casts fields without validation: a non-integer offset or a negative limit is not rejected (upstream Schema decoding does). `INPUT_SCHEMA` is hand-written: `required: [path]`, `additionalProperties: false`, the same descriptions, `limit` with `minimum: 0`. `OUTPUT_SCHEMA` is a hand-written `anyOf` of the three shapes; upstream's generated JSON schema text was not reproduced.
D4 Errors. Upstream `ToolFailure({message, error})` is `Runtime.Failure(message, error)`. The mapping (known read errors keep their message, anything else becomes `Unable to read <path>`, a `ToolFailure` passes through) is ported. The test's `settle` assigns `type`: permission rejection -> `permission.rejected`, failure with a cause -> `unknown`, bare failure -> `tool.execution`. That classification is inferred from the expected results, because the runtime that assigns it is not ported.
D5 Code Mode. `codemode` is a parameter of `Read.execute` (the oversized-line failure). The tool runtime's Code Mode context is not ported, so the registered direct tool always passes `false`.
D6 Skill branch. Ported in `Read.readSkill` against `Read.Skills`, with the upstream order of permission checks, the `skill` and `read` approvals, the in-memory virtual files and the NotFound mapping. The Skill service itself (`isUri`, `parseAddress`, `locate`, `manifest`, `files`, `read`, `approval`) is not ported; the test's `Skills` fake knows no skills. `Environment.makeFiles(Environment.makeMemoryDriver())` is `Deps.memoryFiles()`.
D7 Session instructions. Upstream `sessionInstructions.discover` is `Read.Instructions`. The test fake reads `AGENTS.md`/`CLAUDE.md` in the target folder and the folders above it below the location (stopping at the location), which is what the upstream expectations need. The real upward walk and its rules are not ported.
D8 Result types. `ReadFilesystem.Result` is `TextPage | DirectoryContent | Media`. `toMap()` gives the upstream JSON keys, leaving out absent optional keys (`next`, `oversized`); `Media.toMap()` leaves out the bytes, which tests check separately. Offsets are `long` internally, line numbers and counts `int`. `oversized.bytes` is `int`.
D9 Node semantics. `split("\n")` is `split("\n", -1)`. `page.offset || 1` and `page.limit || MAX` treat 0 as absent, as upstream does. `Buffer.byteLength` is `Bom.encodeUtf8(...).length`. `TextDecoder` (lossy, BOM kept) is `new String(bytes, UTF_8)`: Java's replacement of malformed sequences can differ from WHATWG's on some malformed input (same as pilot D6). `localeCompare` is `Collator.getInstance(Locale.ROOT)` (ICU approximation). `toLowerCase` is `Locale.ROOT`. `toLocaleString("en-US")` is `%,d` with `Locale.US`. `toFixed(1)` is `%.1f`.
D10 Paths. Node `path` on POSIX is re-implemented: `dirname`, `basename`, `extname` (Node rules), and `join`/`relative` through `java.nio.file.Paths` (normalizing). Each environment's `path` module is not modelled; the only environment is local POSIX. `FSUtil.contains` is a local `contains` stand-in. `pathToFileURL(p).href` is `Path.toUri()`.
D11 Image normalization. Upstream runs media through `Image.normalize` (resize, JPEG transcode, size limits, "[N image omitted]" notes) in core/src/image.ts, which is not ported. The read tool's own output is ported unchanged; the two small-PNG tests pass through because their fixtures need no normalization. Nine tests that depend on it are disabled.
D12 Files backend. `Environment.Files` is the existing `Files.Files_` interface. Test backends: `LocalFiles` (java.nio, real temp directories, `stat` does not follow symlinks, `list` keeps each entry's own type: symlink/directory/file/other) and a memory backend keyed by absolute path with directories implied by files. `Synthetic` is upstream's `synthetic(...)` helper. Upstream's Windows early returns are not ported (Linux only).
D13 Mime. `packages/core/src/Mime.java` ports `detectMedia` (magic bytes, the ai sniffer `MediaType.detectMediaType`, and the PDF-header regex on Latin-1 text) and `audioVideo`. `isText` is `CharsetDecoder` with REPORT (incomplete trailing sequences are not errors, as with `stream: true`).
D14 Tests. Flat JUnit classes; upstream describes appear in `@DisplayName` or the class name instead of `@Nested`. Loops are `@TestFactory` (scan-range samples: 4 dynamic tests; serialization cases: 15), so 31 and 41 methods run 48 and 41 tests. Expected values are maps or lists (`toMap()`), not JSON literals. Titles are verbatim.
D15 Test-level deviations (titles and inputs unchanged):
- "registers, authorizes, and reads through the location filesystem": checks the `read` definition (name, description), not the registry listing (`["read", "execute"]`) or the deny-rule filtered listing.
- "returns a small PNG as native media...": the second read's metadata/content check is kept; the Image normalization step is not run (D11).
- "returns the last lines..." etc.: no change.
- "does not read a recovered filename...": `requested` is absolute inside the location, so its resource is the relative name (the fake's resource rule).
- "returns missing paths...": same message; permission assertions and read list checked.
- Tests with `live` in upstream run on a real temp directory with `LocalFiles` as the location (readReal/readMissing); the others use the memory backend at `/__cwd__` (upstream `process.cwd()`).
- Symlink tests run on Linux (no win32 skip needed).
- The external-directory tests seed `/external-read/...` in the memory backend (as upstream seeds through its memory driver), so nothing is written to the real root.

## Shims / gaps found

- Tool runtime (`core/src/tool/runtime.ts`): no registry snapshot, codemode catalog, content normalization, or error `type` classification; the read tests assume the classification in D4.
- Skill service (`core/src/skill.ts`): not ported; `Read.Skills` is the narrow surface the read tool needs. The skill test is disabled until it exists.
- Image (`core/src/image.ts`): not ported; the nine image tests are disabled (D11).
- Session model request (`core/src/session/model-request.ts`): `unsupportedParts` not ported; the audio test is disabled.
- `FileAccess` stand-in: no real symlink/approval-scope logic; the test fake implements the simplified external-directory rule (same caveat as the write/edit pilot).
