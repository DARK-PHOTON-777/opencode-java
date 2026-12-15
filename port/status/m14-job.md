# m14: job.ts registry (faithful port, local environment)

Upstream: `opencode/packages/core/src/job.ts`, `job/list.ts`, `job/recovery.ts`, `job/sql.ts`, and the schema
`opencode/packages/schema/src/job.ts` (not previously ported under `packages/schema/src`, so it is ported here).

| upstream | java | status | notes |
|---|---|---|---|
| opencode/packages/core/src/job.ts | packages/core/src/Job.java | done | Registry; `Job.make(store, bus, scope)`. `Job.node`/Layer not ported. Bus and drizzle Database are stand-ins (see below). |
| opencode/packages/core/src/job/list.ts | packages/core/src/job/JobList.java | done | Named `JobList` (clashes with `java.util.List`). Reads a `Sql.Store` plus a registry snapshot supplier. |
| opencode/packages/core/src/job/recovery.ts | packages/core/src/job/Recovery.java | done | Sealed union with `kind()`. `RecoverySchema` decode (`decodeUnknownOption`) not ported: rows are typed. `Environment.Place` carried as a map. |
| opencode/packages/core/src/job/sql.ts | packages/core/src/job/Sql.java | done | `Row` (camelCase columns), narrow `Sql.Store`, in-process `Sql.Memory` stand-in for drizzle, including the session and inbox hooks that `acknowledge` reads. |
| opencode/packages/schema/src/job.ts | packages/schema/src/Job.java | done | Records tagged by `kind()`, `Time`, `Updated` payload, `EVENT_UPDATED = "experimental.job.updated"`. Effect Schema validation and `Event.ephemeral` wiring not applied. |
| opencode/packages/core/test/job.test.ts | packages/core/test/JobTest.java | partial(3 disabled) | 30 upstream `it.live` cases, same titles. 27 pass, 3 `@Disabled`. |

## Counts

| Test class | Passing | Disabled (reason) | Upstream file |
|---|---|---|---|
| `JobTest` | 27 | 3 | `core/test/job.test.ts` (30 `it.live`) |

Disabled, with exact titles:
- `needs: packages/core/src/database/migration/20261030054400_job.ts`: `migrates legacy kv job.background/* markers into the job table`
  (needs the job migration and the KV table).
- `needs: packages/core/src/codemode/job.ts` (CodeModeJob, CodeModeAgents, waitBackground not ported):
  `a Code Mode script moved to the background sends no more progress, so no more of its changes`,
  `sends no notice for a Code Mode script whose worker closed before it settled`.

Stable: three consecutive runs, 27 passing each time.

## Differences from upstream

1. Stand-ins. `Database` is replaced by `Sql.Store` (the queries `job.ts` and `list.ts` run). `Sql.Memory` is the
   in-process implementation, with `putSession` and `putInbox` hooks for the acknowledge transaction. `Bus` is
   `Job.Bus` (`publish(type, payload)`), nullable. `Layer`/`Context.Service` wiring is replaced by
   `Job.make(store, bus, scope)`, which returns the `Job.Service` directly. `Job.SERVICE` is the context tag.
2. Direct style. Each service method returns an `Effect` whose body runs on the calling fiber. The upstream
   `SynchronizedRef` is a lock-guarded value (`Sync`). Plain Java runs inside the lock, and Deferred settlement and
   scope closing run after it, as upstream does.
3. Start. Upstream forks with `startImmediately`, so the run has begun before `start` returns. The Java start waits
   on a `began` Deferred that the run body completes. A finalizer on the job scope releases the wait if the scope
   closes first.
4. Interruption. The run is wrapped in `Effect.interruptible` (upstream `restore(input.run)`), inside an uninterruptible
   start. A fiber interrupt reaches the body as `Fiber.Interrupted` or as the `InterruptedException` that a blocked wait
   raises; both count as cancellation (`Job.isInterrupted`).
5. Defects. effect4j defects must be `Throwable`, so a non-Error defect value (upstream `{ code }`) is carried as
   its JSON message in the test. `Job.errorText` renders a non-Throwable defect as JSON for other callers.
6. Race and timeout. effect4j has no `raceFirst`/`timeoutOption`. `Job.raceFirst` forks each branch and interrupts the
   losers. `timeoutOption` races the Deferred against `Effect.sleep`.
7. Test hook. `Job.blockingSessions(service, id)` (not upstream) lets the tests wait for a forked `block` to register.
   Virtual-thread forks are not synchronous as upstream's are.
8. Callback case. effect4j has no `Effect.callback`. `ignores an obsolete callback ...` hands out a Runnable through a
   Deferred and settles the stale output from it. The interrupted run cannot resume, so the case checks the same
   ordering without a true resume.
9. Test stand-in. `AuthorizationError` (upstream Integration module) is a test-local RuntimeException whose message is
   its cause's message, which reproduces the upstream error rendering.
10. Ids. `SessionMessage.ID_create()` (`msg_` prefix) is the notification ID source. Session IDs are plain strings.

## Not ported / gaps

- `Job.node` (global node with `Database.node`/`Bus.node` deps) and `Job.make` as an Effect.
- Recovery JSON decode from the SQL column (`RecoverySchema` decode) and Effect-Schema validation of `job.ts` records.
- The migration `20261030054400_job` and the legacy KV import (`job.background/*`), so the KV test is disabled.
- `CodeModeJob` (`codemode/job.ts`), so the two Code Mode cases are disabled.
- Real database persistence: `Sql.Memory` is process-lifetime only, so `recovers a background marker after its
  process-local registry closes` is modelled with a shared in-memory store that outlives the first registry.

## Verification note

Compiled and run with the brief's devcontainer command, `--release 21`, with explicit file lists. The committed
`packages/core/src/Permission.java` in this working tree references `AgentInfo`, which is an untracked file from another
batch. For the run only, a copy of `Permission.java` with `AgentInfo.DEFAULT_ID` replaced by `"build"` was compiled in
the container instead, and `PermissionTest.java` was left out. Nothing in the repo was changed for this.
