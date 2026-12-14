# m13: permission.ts and file-access.ts (faithful port, local environment)

Upstream: `opencode/packages/core/src/permission.ts`, `permission/saved.ts`, `file-access.ts`; the policy half
(`permission/policy.ts`) was already ported as `packages/core/src/permission/Policy.java`.

Files:
- `packages/core/src/Permission.java`: `Permission.Engine` (upstream `Permission.layer`), the narrow dependency
  interfaces (`SessionRules`, `AgentRules`, `Listener`, `Evaluator`, `Asker`), in-memory `MemorySessions` and
  `MemoryAgents`, and the pure helpers `site`, `evaluate`, `isActionDenied`, `request`.
- `packages/core/src/permission/Saved.java`: `Saved.Store` (narrow) and `Saved.Memory` (process-lifetime).
- `packages/core/src/FileAccess.java`: upstream `file-access.ts` for the local environment, `FileAccess.Live`.
- Tests: `packages/core/test/PermissionTest.java`, `FileAccessTest.java`, `FileAccessPathTest.java`.

## Counts

| Test class | Passing | Disabled (with reason) | Upstream file |
|---|---|---|---|
| `PermissionTest` | 36 | 17 | `permission.test.ts` |
| `FileAccessTest` | 11 | 1 | `file-access.test.ts` |
| `FileAccessPathTest` | 24 | 1 | `file-access-path.test.ts` |

`PermissionTest` also has one extra test that is not an upstream title: `denies an ask made with no Asker, and queues
nothing`. The whole core suite: 192 passing, 0 failing, 36 skipped (the 19 above, plus 17 pre-existing skips). All
`Tool*Test` classes pass unchanged. The stand-in `Service` interfaces they implement are unchanged.

Build used: the brief's devcontainer command, plus `--release 21` javac over the sources and the three new tests.
The untracked shell-port files (`Shell.java`, `shell/{Capture,Parse,Permissions,Select}.java`,
`tool/plugin/Shell.java`, `ShellTest.java`, `shell/ParseTest.java`) were excluded from the compile because they were
mid-edit by the other agent. Nothing in them was touched.

Disabled cases (exact upstream titles, reasons as in the test source):
- Paired machines (not ported): `matches machine paths with the same rules as local paths`, `matches a Windows
  machine's file rules without case on any server`, `uses each paired machine's reported OS case-sensitivity across
  connects and transient disconnects`, `asks for machine-specific {read,edit,external_directory} rules` (3),
  `refuses machine-specific {read,edit,external_directory} rules` (3), `applies saved broad approvals to machine paths
  with normal configured deny precedence`, `skips remote stat RPCs when resolving inside a paired machine's working
  directory` (FileAccess).
- Default agent catalogue (`Agent.Info.default`, not ported): `applies default environment-file exceptions equally to
  local and machine paths`, `preserves global edit asks and denies`, `preserves global shell asks and denies`.
- Build-agent fallback for a Session without an agent: `uses build permissions when the Session agent is omitted`.
- Shell scanner, owned by the shell port: `shell scanner permission impact` (the upstream describe has a generated
  title per fixture; one disabled placeholder carries the describe title).
- Experimental hooks (not ported): `experimental.tool.auto deny ...`, `experimental.permission.save deny ...`.
- Memory environment driver with driver-level symlinks (`Environment.makeMemoryDriver`, not ported): `stats and finds
  the repository through the Location's Environment driver`. The same repository rule is covered on the host disk by
  `saves external approval at the enclosing repository on the host filesystem`.

## Differences from upstream

### Permission (permission.ts)

1. Paired machines are absent: no `machine` on a target, no `machineCaseInsensitive`, no `Machines.Service`, no
   `Environment.Service`/`Location.Service`/`Flag` reads. `evaluateOptions` is not ported; every evaluation passes
   `EvaluateOptions = null`, so case rules are the host-OS defaults from `Policy.ignoresCase`.
2. Managed policy is absent: no `ManagedPolicy.statements/toolPolicy/saveDenied`, so the managed-`deny`/`ask` branches
   and `required: true` request metadata never occur.
3. Sessions: upstream reads `SessionStore`. The Java `SessionRules.get(sessionID)` returns a `SessionEntry(agent,
   permissions)` or null. A missing Session fails with `Session.NotFoundError` (typed `Eff.Failed`), and the auto-settle
   after `always` skips such a request, as upstream does.
4. Agents: `AgentRules.permissions(agentID)` returns null when the agent is unknown or has no rules, which gives
   upstream's `missingAgentPermissions` (deny everything). No primary default-agent fallback (`build`) for a Session
   with no agent: that is an Agent-service behaviour.
5. Bus: `Listener.publish(type, data)` gets `"permission.asked"` (the `Request`) and `"permission.replied"`
   (`Engine.Replied(sessionID, requestID, reply)`). There is no bus subscription, so the `SessionEvent.Deleted` ->
   `InteractionSettlement.settle` reject path is not ported; the CLI must call `close()` or reject on session delete.
6. Saved approvals: `Saved.Store` replaces `PermissionSaved.Service` and the SQL table. `Saved.Memory` is in-process,
   so "always" is remembered for this process only. `Saved.Info` ids use a `psv_` prefix, not the schema branded ids.
   `update` throws `Saved.UpdateError` with tag `PermissionSaved.NotFoundError` or `PermissionSaved.ConflictError`;
   the unique (project, action, resource) index is simulated. `add` of an existing row is a no-op, as `onConflictDoNothing`.
7. Plugin hook: a single `Evaluator` for `permission.evaluate` (identity by default), with the mutable
   `EvaluateEvent` (effect, message). The other upstream hooks are not ported.
8. `Unattended` is a `Supplier<List<Rule>>` set at construction (null = not unattended), not a `Context.Reference`.
   The branch logic is upstream's, including the downgraded-allow case.
9. Asker (new; no upstream equivalent): `Permission.Asker.ask(Request)` returns an `Answer(reply, message)` to settle
   at once (once / always / reject), or null to defer: the reply then comes through `Engine.replyNow(id, reply, msg)`.
   An Asker-less `Engine` denies every ask: `assertPermission` fails with `BlockedError`, and `ask()` returns effect
   `deny` and queues nothing. `always` saves the request's `save` patterns and auto-settles matching pending requests.
10. Errors: `DeclinedError` is a defect (`Die`), as upstream. `CorrectedError` is a typed failure carrying feedback.
    `AlreadyExistsError` is typed (`Eff.Failed`). `BlockedError` keeps its 3-argument constructor and gains a reason.
    A missing pending request on `replyNow` throws `Engine.NotFound`, a defect, not upstream's typed
    `Permission.NotFoundError`.
11. Ids are plain strings with a `per_` prefix (`Permission.newID()`); upstream's branded `ID` is not modelled.
12. `nested(call, parent)` returns `AutoCloseable` instead of an `Effect` requiring `Scope`.
13. `close()` rejects all pending requests with `DeclinedError` (upstream: finalizer). The CLI must call it.
14. Request metadata: nulls are dropped recursively, as upstream's `withoutUndefined`. The JSON encode check in the
    upstream "drops undefined metadata" test (HttpApi `toCodecJson`) is not ported; the object shape is asserted.
15. `Permission.request(context, ...)` now carries `messageID` and `agent` from the invocation (upstream
    `Permission.invocation`). The 6-argument `AssertInput` constructor is kept; the new components are `messageID`,
    `agent`, `id`.
16. Service surface: the tools' `assertPermission` and `allows` are unchanged. `ask`, `reply`, `assertNotDenied` are
    new `default` methods that throw `UnsupportedOperationException` on a stand-in; `Engine` implements them all.
    The `Engine` public surface also has `list`, `get`, `forSession`, `askQueued`, `replyNow`, `nested`, `close`.
17. `evaluate`, `isActionDenied` and `site` are static methods of `Permission`, and they call `Policy` directly. The
    upstream `Permission.Policy` namespace is `opencode.core.permission.Policy`.

### FileAccess (file-access.ts)

1. Local environment only. The `place`/`environments`/`machines`-flag path, the `Environment.CurrentWorkingDirectory`
   override, and `reachable`/`availability` (cold sandbox wake) are not ported. `Location` is the record
   `FileAccess.Location(directory, projectDirectory)`, which is both the working directory and the worktree.
2. POSIX path rules only (upstream `path.posix` for a local non-Windows host). Windows drive and UNC handling of
   `resolve`/`relative`/`dirname` is not ported. `FsUtil.windowsPath` is applied in `resolvePath`, a no-op off Windows.
3. `locate` returns a `Target` (absolute, resource = absolute, no boundary). Upstream returns an `Environment.Place`.
4. `resolve` internal case: `resource` is the relative path, escaped with `./` when it reads as a reserved prefix
   (`local:`, `wrk_...:`); `reservedOnly` is always true because machines are off. Upstream uses
   `EnvironmentPath.local`, whose parse also covers machine names; that branch is unreachable here.
5. `externalBoundary`: a missing target's type is `null` (upstream `Environment.NotFound` caught); a directory is its
   own boundary; otherwise the parent. `save` widens to the enclosing repository (`.git` or `.hg`, via `Files.exists`,
   which follows a final symlink). A failed probe means no repository, as upstream `orElseSucceed`.
   `narrowCold` (no-type cold sandbox) is unreachable for the local environment, which is always ready.
6. `authorizeExternal`: builds the batched `external_directory` request and asserts it. The upstream `narrowed`
   branch (`permission.allows` pre-check then `assertNotDenied`) only runs for a cold/remote environment, so it is not
   ported. The 3-argument overload with `metadata` is a `default` on `Service` (ignores metadata for stand-ins);
   `Live` implements it.
7. `authorizeRead`: `siblingOf` as a `Target` (upstream `ReadOptions`), with `kind = "file"` when supplied. The
   sibling check is the directory of the recovered target equal to the directory of `siblingOf`. The `base`
   argument for another environment is not ported.
8. `always(target)` is `"*"` (upstream's machine branch is absent). `key(target)` now has the upstream form
   `"<len>:<envId>:<absolute>"` (it was the absolute path only). `FileMutation` uses `key` only as a lock key.
9. `Invocation` gains `agent` and `messageID`; the 2-argument constructor is kept (both null).
10. Home: upstream `Global.Path.home` is the constructor argument `home`, defaulting to `user.home`.
11. Symlinks: internal paths are lexical (a symlink inside the Location is not resolved, as upstream). External
    boundary type follows the final symlink (`Files.typeFollowing`); `Files.exists` for repository search follows it.
12. `Target` gains `externalDirectory` (`ExternalDirectory(action, directory, resource, save)`); the 3-argument
    constructor is kept. `Target.machine` is absent.
13. The `normalizes Windows shell drive path ...` cases (`/c/`, `/C:/`, `/cygdrive/c/`, `/mnt/c/`) are asserted with
    their POSIX expectations (unchanged input); the Windows branch is untested here (no Windows host in this environment).

## What the CLI must supply

To use these, the CLI (or any host) builds one `Permission.Engine` and one `FileAccess.Live` per process:

1. A files backend for the local environment: an implementation of `opencode.core.environment.Files.Files_`
   with `stat` (describes the entry itself, not following a final symlink), `read` (follows a final symlink),
   `list`, and `realpath`; the other operations are needed only by the write path. Note: the only implementation
   in the repo is the test fake `packages/core/test/SearchFiles.java`. A production disk backend is still needed.
2. `new FileAccess.Location(directory, projectDirectory)`: the session's working directory and the project worktree.
3. `new Permission.Engine(projectID, sessions, agents, saved, listener, evaluator, unattended, asker)`:
   - `projectID`: the string scope of saved approvals (upstream `location.project.id`).
   - `sessions`: a `Permission.SessionRules` answering `SessionEntry(agent, permissions)` or null for an unknown Session.
     `Permission.MemorySessions` is the in-memory version.
   - `agents`: a `Permission.AgentRules` answering the agent's rules, or null when unknown. `Permission.MemoryAgents`.
   - `saved`: a `Saved.Store`. Use one `Saved.Memory` per process for process-lifetime "always"; a database-backed
     store is needed for persistence across restarts.
   - `listener`: optional `Permission.Listener` (null = none), e.g. to render the prompt or broadcast events.
   - `evaluator`: optional `Permission.Evaluator` (null = identity).
   - `unattended`: optional `Supplier<List<Rule>>`; null = not unattended.
   - `asker`: a `Permission.Asker`. Return `new Permission.Answer("once"|"always"|"reject", feedbackOrNull)` to
     settle, or null to defer and answer later with `engine.replyNow(requestID, reply, message)`. With no asker set,
     every "ask" denies. Set it with `engine.setAsker(...)` or pass it to the constructor.
4. `new FileAccess.Live(files, location, engine, homeDirectory)` (home defaults to `user.home` in the 3-argument
   constructor). The tools use `engine` as their `Permission.Service` and `FileAccess.Service` as their access.
5. Call `engine.close()` at shutdown (rejects pending requests with `DeclinedError`), and reject pending requests
   when a session is deleted (no bus subscription does it here).
6. Handle `DeclinedError` as a defect (`Exit.Die`), and `CorrectedError` as a typed failure whose `feedback` the model
   should read. `BlockedError` is the typed denial, with `reason` set to the "nobody is present" message for an
   unanswerable ask.
7. Relying on upstream's `reply` ordering for "reject" (same-message siblings also rejected) and "always" (pending
   requests that now allow are auto-approved) is automatic in `Engine.replyNow`.
