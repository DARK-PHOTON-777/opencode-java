# m13: shell tool (local, foreground)

Build: explicit javac file list, `Permission.java` taken from `HEAD` (the working-tree copy is mid-edit by the
permission agent and does not compile). Run: `opencode-java-dev` container, JUnit console standalone.

Result (Linux): **95 test methods found across 4 classes: 48 passing, 0 failing, 41 disabled, 6 aborted** (the 6 are
Windows-only cases that abort on Linux by design, `Assumptions.assumeTrue(WINDOWS)`).

| Upstream test file | Java test | Declarations (upstream) | Java methods | Runs | Disabled | Result |
|---|---|---|---|---|---|---|
| core/test/shell.test.ts | packages/core/test/ShellTest.java | 13 | 13 | 7 | 0 | 7 pass, 6 aborted (Windows-only) |
| core/test/shell-result.test.ts | packages/core/test/shell/ResultTest.java (pre-existing, unchanged) | 5 | 5 | 5 | 0 | 5 pass |
| core/test/shell-parse.test.ts | packages/core/test/shell/ParseTest.java | 13 plain + 2 `test.each` = 15 | 15 | 24 cases (4 + 7 from the two `test.each` tables, 13 plain) | 0 | 24 pass |
| core/test/tool-shell.test.ts | packages/core/test/ToolShellTest.java | 53 | 53 | 12 | 41 | 12 pass |

Case counts: the upstream `test(`/`it(` grep count per file is 53 (tool-shell), 13 (shell), 5 (shell-result) and
15 declarations (shell-parse, 13 plain plus 2 `test.each`). ParseTest runs 24 cases through its two
`@ParameterizedTest` tables. Upstream `for` loops inside tool-shell (per shell, per fixture, per reply) expand at run
time; the Java file has one method per declaration, so its method count is 53 and the run count is not the upstream
expansion. Shell-parse, shell and shell-result declaration counts match exactly.

## Source files

`<upstream path> | <java path> | status | notes`

core/src/tool/plugin/shell.ts | packages/core/src/tool/plugin/Shell.java | partial | foreground local path; see D1-D8
core/src/shell.ts | packages/core/src/Shell.java | partial | local spawn, stop, timeout, result, truncation; see D2, D4, D10
core/src/shell/select.ts | packages/core/src/shell/Select.java | done | Linux paths tested; Windows branches ported, not run here (D6)
core/src/shell/parse.ts | packages/core/src/shell/Parse.java | done | uses pre-existing Scan.java (scan.ts port)
core/src/shell/permissions.ts | packages/core/src/shell/Permissions.java | done with stand-ins | see D9
core/src/shell/capture.ts | packages/core/src/shell/Capture.java | partial | local file capture and reads only; remote parts not ported (D11)
core/src/shell/result.ts | packages/core/src/shell/Result.java | done (pre-existing, reused, not modified) | ResultTest passes
core/src/shell/scan.ts | packages/core/src/shell/Scan.java | done (pre-existing, reused, not modified) |

## Test files

core/test/tool-shell.test.ts | packages/core/test/ToolShellTest.java | partial (12 run, 41 `@Disabled("needs: ...")`)
core/test/shell.test.ts | packages/core/test/ShellTest.java | done (7 run on Linux; 6 Windows-only, aborted on Linux)
core/test/shell-result.test.ts | packages/core/test/shell/ResultTest.java | done (pre-existing)
core/test/shell-parse.test.ts | packages/core/test/shell/ParseTest.java | done

Runnable in ToolShellTest (foreground, through the fixture): resolves a relative workdir; reports a missing workdir;
permissions compound commands separately; captures stderr-only and mixed output; rejects a workdir that stops being a
directory during approval; puts the exit status after the truncation marker; returns a fast foreground result;
keeps whole lines at both ends; keeps the start and end of a single long line; cuts both ends on whole UTF-8
characters; numbers lines exactly when the line limit truncates; words the status as an exit code.

Disabled groups (the `needs:` text names the upstream module each one waits for):
- 8 scanner-permission cases and 2 conditional-substitution declarations, the compound and ordinary-syntax declarations
  (permission rules, saved approvals and agent permissions): `packages/core/src/permission.ts`, `permission/saved.ts`.
- 6 external-directory cases (`packages/core/src/file-access.ts`).
- 12 background and job cases (`packages/core/src/job.ts`).
- 2 Code Mode cases (`packages/core/src/codemode`), 2 automation cases (`packages/core/src/automation/`).
- 1 daemon-only case (`persistent-pty.ts`, out of scope), 2 user-stop cases (`tool/runtime.ts` cancel path).
- 2 progress and tracer cases (`ctx.progress`; no Effect tracer), 1 retention case (`shell.ts` eviction).
- Disabled methods are empty: their bodies are not translated (the brief asks for `@Disabled` rather than porting
  those subsystems).

## Stand-ins

- `packages/core/src/FileAccess.java` (read-only, not edited): used as `Service.resolve(path, kind)`, `Target`, `Environment`.
  `resolve` takes an absolute path; upstream takes a `base`. `externalDirectoryRequest` is not in the stand-in and is
  defined in `shell/Permissions.java` (D9).
- `packages/core/src/Permission.java` (not edited; the `HEAD` copy compiled against): `AssertInput`, `BlockedError`,
  `Service.assertPermission/allows`. The fixture's permission service records requests and fails the action named in
  `denyAction`. No agent or saved-approval rules.
- `packages/core/src/permission/Policy.java` (existing): `Policy.empty` and `Policy.hasDeny` are used; no rules are
  supplied (D10).
- Test fixture: `ToolShellTest.Fixture` (real tmp dir, real `sh`, a recording permission service, file access that
  accepts any absolute path).

## Differences from upstream (all of them)

D1 Foreground only. Not ported: background jobs (`background` input is accepted and ignored; the command runs in the
foreground), the notification, `notify`, `reattach`, `backgroundResult` used by the job path, `cancelled`, `cancel`,
`reconnect`, `running` map and the durable `start/wait/cancel` phases (`Tool.durable`). Upstream `Shell.create` passes
`waited`/`retain`; Java's `Create` carries them but they have no effect.

D2 Services and layers omitted. Upstream `Session`, `Agent`, `Job`, `Bus`, `Environment` (remote), `Workspace`,
`Machine`, `Flag` (full_codemode), `RipgrepBinary`, `PluginHooks` (`shell.create.before` and `execute.after`),
`Config` (`tool_output` limits), `Global` (data dir), `PersistentPty`/daemon, `CodeModeAgents`/`CodeModeTool`.
`Shell` is an instance created with an output directory; `Select.envShell` replaces `process.env.SHELL`.
The `ToolOutput` limits are constants in `opencode.core.Shell` (`MAX_LINES = 2000`, `MAX_BYTES = 50 KiB`), because
`core/src/tool-output.ts` is not ported.

D3 Foreground timeout. Upstream moves a direct call's command to the background when its timeout expires. Here the
command is stopped (SIGTERM, then SIGKILL after 3 s) and the call fails with the timeout message from
`resultMessages` (upstream's automation path). Output is the same text; the mechanism differs.

D4 Process control. Java cannot start a process group. A stop signals the descendants found at that moment, then the
process. Only signals this runner sent are reported: exit 128+n with a signal this runner sent becomes
`signal: SIGTERM|SIGKILL`; any other exit is an exit code.

D5 Environment and stdin. The child environment is the JVM's `System.getenv()` plus `TERM`, `OPENCODE_TERMINAL`, `AGENT`,
`OPENCODE`, `AI_AGENT` (upstream also sets `OPENCODE_SESSION_ID` from the session, which is not modelled, and an
optional `rg` PATH entry). Stdin is a closed pipe (upstream: `ignore`).

D6 Windows. `Select` ports the Windows branches (`pwsh`/`powershell`, Git Bash, `COMSPEC`, `FsUtil.windowsPath`) but
they are not run here; only the `ShellTest` cases that run on Linux have been executed. Upstream `which` is replaced
by `opencode.core.util.Which`.

D7 `Select` state. `resolve` caches per priority and `bin` as upstream does. `reset()` clears it. `gitbash`'s
`stat` treats EACCES as "missing" (upstream throws); `environment()`/`resolve()` read `Select.envShell`, not the env.
The `State`/bus `Updated` event is not ported (no tool reload).

D8 Schemas and descriptions. Descriptions and the structured-output schema are upstream text (verbatim, checked by eye).
Effect `Schema` JSON generation is not available, so `INPUT_SCHEMA` and `OUTPUT_SCHEMA` are hand-written maps.
Upstream `Input` decodes with Effect Schema; Java `Input.from` casts without validation.

D9 Permissions. `Permissions.requests` takes `root` (external paths are measured against it; upstream measures against
the project root) and `home` (the server home for `~`, upstream `Global.Path.home`). Directory operands are resolved
against the target's absolute path before `access.resolve` (the stand-in takes absolute paths). `externalDirectoryRequest`
is a local stand-in for upstream's `FileAccess.externalDirectoryRequest`. The `save: undefined` for `once` is kept.
`UnverifiableError` and the unanalyzable-command fallback follow upstream text and branch order.

D10 Permission assertion. The fixture records `AssertInput` (sessionID, callID, action, resources, save, metadata).
Upstream's request also carries `agent` and `source` (tool message id); `AssertInput` has no such fields, so those
are not checked. The policy passed is `Policy.empty`, so agent and session rules are not evaluated.

D11 Capture. The local file store, byte and newline counts, `readRange`, the truncation algorithm (`keepEnds`,
`startEnd`, `endStart`, `cutNote`, `splitCharacter`, `formatSize`) and the result text are ported. Not ported: remote
storage paths, the remote output sweep (`sweepRemoteOutputDir`), the retrying file store over `Environment.Files`,
`createFileStore`, `cleanup()` (the hourly sweep), the UTF-8 streaming decoder subtleties for a live file
(`splitCharacter` handles only the complete-character and unfinished-at-EOF cases), and paged `Shell.output`.

D12 Tool result. `toolResult` builds the structured output (`output`, `wallTimeSeconds`, `exitCode`, and optional
`signal`, `killed`, `fullOutputPath`, `pid`, `shellID`), the text content and metadata as upstream does. `fullOutputPath`
is set when the output was truncated (upstream also sets it for a running command). The `ToolResult` record is
upstream's `{ output, content, metadata }` triple.

D13 Errors. A workdir failure (`Working directory does not exist` / `is not a directory`) fails with that exact
message, as the upstream test expects; other runner failures fail with `Unable to execute command: <command>`.
Upstream wraps every failure with `toolFailure`; the Java Failure carries the cause object.

D14 Code Mode. `description(shell, codeMode)` is ported, but the tool is registered with `codemode: false`; the
full_codemode entry (`pinned`, the Code Mode input without timeout/background) is not modelled.

D15 Plugin registration. `Shell.plugin(ctx, deps)` mirrors `Write.plugin`: `ctx.tool().transform(editor -> editor.add(...))`.
Upstream also subscribes to `ShellSelect.Event.Updated` to reload the description; not ported.

D16 Shell lookup for the tool. `Dependencies.shellName` is the resolved config shell path (upstream: compatible shell
for the description, config shell for the run). Upstream uses `compatibleShell` for the run; the fixture uses the
config resolution, which is the same on Linux.

D17 Tests. JUnit flat classes (`@DisplayName` on the class for each `describe`). One method per upstream declaration.
Disabled methods have empty bodies. Test-only dependencies on coreutils (`cat`, `head`, `tr`, `sleep`) are the same
commands upstream uses; the product itself only needs the shell.

D18 Parse. `path.posix` and `path.win32` are the `windows` flag of `Parse.Options`. Upstream `home: null` is
`Options.remote`. JS regex `\s` is ported as an explicit Unicode whitespace class; `\w` is Java's ASCII class.
`/etc/passwd` lookup and `os.userInfo` are replaced by `/etc/passwd` and `user.name`/`user.home`.

D19 Errors. `ShellParse.OpaqueError`, `ShellPermissions.UnverifiableError` and `Shell.NotFoundError` are Java records
implementing `effect4j.Tagged` with the upstream `_tag` values. `Shell.NotFound` is the unchecked form the synchronous
API throws.

D20 Result.java (pre-existing) is reused without changes; ResultTest (5/5) was already green.

## Shims and gaps found

- `FileAccess.Service.resolve` has no `base` argument and no `externalDirectoryRequest`; both are needed by the
  scanner-permission and external-directory cases. Permission agent should add them to the stand-in or the real port.
- `Permission.AssertInput` lacks `agent` and `source`; upstream's request carries them.
- `opencode.ai.Tool` has no progress callback, cancel or durable phase; those cases are disabled.
- No Effect tracer in effect4j (span assertions dropped, as in the write/edit batch).
- Tool output limits (`core/src/tool-output.ts`) are not ported; the constants in `Shell.java` should be replaced by
  the real module when it lands.
- The `packages/core/src/Permission.java` working copy does not compile at the moment (other agent in progress); this
  batch was checked against the `HEAD` copy and is not affected otherwise.
