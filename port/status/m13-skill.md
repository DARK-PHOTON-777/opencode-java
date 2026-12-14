# m13: skill, skill instructions, skill tool

Build: the command in the batch brief (devcontainer, explicit javac file list over effect4j, packages/*/src and the three test files). Result: **20 tests passing, 5 disabled, 0 failing** (`SkillTest` 12/16, `ToolSkillTest` 1/2, `InstructionsTest` 7/7).

Upstream counts (`test(`/`it(`/`it.live(`/`it.effect(`): `test/skill.test.ts` 16, `test/tool-skill.test.ts` 2, `test/skill/instructions.test.ts` 7. Java counts equal these.

Check that the assertions can fail: a mutated expectation in a copy of `SkillTest` fails exactly that test (`expect(...).toBe("MUTANT")`, received `"Initial"`).

Nothing committed; `scripts/ci.sh` not run; `packages/tools`, `packages/cli`, `packages/ai`, `effect4j` not touched. `packages/tools` Skill is not edited.

## Source files

`<upstream path> | <java path> | status | notes`

core/src/skill.ts | packages/core/src/Skill.java | done | namespace functions, errors, LoadReason, Origin, Location, parseAddress/parseFilePath, toModelOutput, prepare, Registry (state), Service. Layer/node and Bus not ported (D1-D4)
core/src/skill/instructions.ts | packages/core/src/skill/Instructions.java | done | `create(Skill.Service)` replaces the Layer; `load(policy)` returns `List<Index.Source>` (D5)
core/src/tool/plugin/skill.ts | packages/core/src/tool/plugin/Skill.java | done | `execute` returns `Result` with output, content and metadata; `tool(...)` and `plugin(...)` (D6-D8)
core/src/skill/discovery.ts (already ported) | packages/core/src/skill/Discovery.java | reused | `isSafeSegment`, `isSafeRelativePath` used as-is

## Tests

core/test/skill.test.ts | packages/core/test/SkillTest.java | partial(4 disabled): 12/16 pass
core/test/tool-skill.test.ts | packages/core/test/ToolSkillTest.java | partial(1 disabled): 1/2 pass
core/test/skill/instructions.test.ts | packages/core/test/skill/InstructionsTest.java | done (7/7, 0 disabled)

Disabled (titles verbatim, bodies empty, reason in `@Disabled`):
- SkillTest "hides and refuses denied skills while organization policy overrides local allows": needs config integration/policy plugin, fixture policy, bus.
- SkillTest "applies configuration precedence to skills without changing their registered values": needs config policy plugin, fixture policy, bus.
- SkillTest "publishes catalog updates when organization policy changes": needs config integration, fixture policy, bus.
- SkillTest "filters values by agent permissions": needs core/src/agent.ts (Agent.Service not ported).
- ToolSkillTest "refuses a policy-blocked skill before authorization or content preparation": needs fixture policy, config policy plugin, and the tool registry (`executeTool`).

## Stand-ins and changed shared files

- `packages/core/src/Permission.java` (additive, the only change to a shared file by this batch): `BlockedError` gets a fourth component `reason`. The 3-argument constructor is kept (ToolWriteTest uses it). `message()` returns `reason` when set, else `Permission denied: <permission>`, as before. Needed so the denial test sees upstream's `Blocked by Acme's policy` text.
- No new Bus, Agent, Config or State stand-ins. `Skill.Registry` rebuilds its state from the active transforms (see D2), so `opencode.core.State` is not used.

## Differences from upstream (all of them)

D1 Layers and services. No `Layer`, `node`, `Context.Service` or `makeLocationNode`. `Skill.Service` is a plain Java interface (upstream `Interface`); `Skill.Registry` is its implementation. Upstream service params become method parameters (`Skill.Service`, `Skill.Scanner`, `Permission.Service` for the tool; `Instructions.create(skills)`). Every Effect error type is `Object`, as in the other ported files.

D2 State. Upstream `State.create` with Scope-bound transforms is replaced by a rebuild: the state is an empty value with every active transform applied in order. `transform(fn)` applies `fn` now and returns a `State.Registration` whose `dispose` removes it and rebuilds. `reload()` rebuilds (so a transform reading a changed variable sees the new value, as in upstream's test). No Scope: disposal is explicit, not on scope close.

D3 Bus. There is no Bus in Java. `Skill.Registry(Runnable onUpdated)` is called after every transform, dispose and reload. Upstream notifies only when the projected value changed (`State.changes`) and always on reload; here every transform, dispose and reload notifies. The tests use the Runnable as the listener (the "publishes updates after committed values are visible" and "stores virtual skill files" cases).

D4 Data types. `opencode.schema.Skill.Info` is a record (immutable), so the state holds a mutable `Skill.Draft` and `Editor.get/list` return drafts (identity preserved). `ID`, `Name`, `FilePath` and `AbsolutePath` are plain strings; `parseFilePath` checks what the branded parser checked (`null` when unsafe). Upstream's branded `FilePath` type is not enforced, so `read(id, "../x")` is a `FileNotFoundError` instead of a type error.

D5 Editor and add. Upstream `add(skill, files, origin)` with `content: string | Effect` is `add(skill, files, origin)` (inline content) and `addLazy(skill, effect, files, origin)`. File values are `String`, `byte[]` or `Effect`. `Editor.update` keeps the draft ID, as upstream does. Ordering of files and skills: `localeCompare` is `java.text.Collator(Locale.ROOT)`; ICU may order some strings differently. Upstream `Skill.Interface.get/resolve/files` return `undefined`; Java returns `null`.

D6 Skill tool result. The `opencode.ai.Tool` boundary only carries an output value, so the tool's `Executor` returns `{directory, content}` (upstream `output`), and `Skill.execute` returns `Result(output, content, name)` with `metadata()` giving `{name, directory}`. Failures are `Runtime.Failure("Unable to load skill <id>", cause)` at each step, mapped to `opencode.ai.Tool.ToolFailure(settleError(...).message())` at the boundary, as in the write/edit pilot.

D7 Tool schemas and input. Input/Output schemas are hand-written maps (`additionalProperties: false`, `required`, the upstream id description). `Input.from` casts without validation (as in the write/edit pilot, D3). Descriptions are verbatim.

D8 Tool options. `plugin(...)` registers with `Context.Options(false, null)`: codemode off and no permission name (upstream passes only `codemode: false`).

D9 Scanner. `Skill.prepare` takes a narrow `Skill.Scanner` (`scan(pattern, Glob.Options)`) instead of `FSUtil.Interface`. The real scanner is `Glob.scan`. `ignoreGlobs` is `FsUtil.ignoreGlobs`, as upstream. `virtualFiles` may be `null` (upstream `undefined`).

D10 Paths. `dirname` and `basename` are POSIX string operations (`/` only), not `path`. Windows drive letters and backslash paths are not handled here, only through `isSafeRelativePath`.

D11 Trim. `toModelOutput` uses a JavaScript-whitespace `trim` (private `jsTrim` in `Skill.java`, same set as `String.prototype.trim`).

D12 Instructions. `Instructions.Summary` is a record with a `Schema.struct(...).as(...)` codec, as in `instructions/agent.ts`. The guidance list is built with `Index.listUpdate`, `Index.make` and `Index.Source.Render` (the same texts as upstream). Upstream's `Instructions.List` alias is `List<Index.Source>`. Upstream `Agent.Info.default(build)` plus `agent.permissions` becomes a `List<Rule>` passed to `Policy.fromRules` (D13).

D13 Agent permissions in tests. `InstructionsTest` passes each case's permission rules directly, not an Agent. The `readInitial` and `readUpdate` helpers are the upstream `test/lib/instructions.ts` helpers, rewritten in the test class with `Index.read/diff/renderInitial/renderUpdate`.

D14 Test-level deviations (titles and inputs unchanged):
- ToolSkillTest "lists available skills...": upstream runs through `executeTool` and the registry (`toolDefinitions`, `registry.snapshot()`), which are not ported. The test calls `Skill.execute` and `tool(...)` directly. `name` and `description` are read from the `Tool` value, the completed/error settlement is computed by the test's `settle`, and the `content` array is checked as `result.content()`. The second denial check through the registry snapshot is dropped (the same call is made directly instead).
- SkillTest "publishes updates after committed values are visible": upstream subscribes to the Bus stream and waits for it. Here the Runnable reads the catalog when the update is published, and the test checks the last value seen.
- SkillTest "stores virtual skill files, notifies...": the bus listener count starts after setup (a flag), matching upstream's `bus.listen` attached after the transforms.
- SkillTest "lists a lazy skill...": upstream's `Effect` `load` is `Effect.sync` recording the name, as in upstream. Upstream's `Skill.read(id, file)` takes a branded `FilePath` (D4).
- Disabled tests have empty bodies (the upstream steps need the unported services listed above).

D15 Build helpers. `Tmp.dir()` replaces `fs.mkdtemp`. `T.live` runs the bodies; `Eff.await` replaces `yield*`. `Eff.Failed` carries typed failures from `Eff.gen` bodies.

## Shims and gaps found

- `Effect.sync` bodies that throw become defects, not typed failures. Typed failures from fakes use `Effect.fail` or `Eff.Failed` inside `Eff.gen`/`Effect.suspend`.
- The upstream `Permission.BlockedError` carries a `reason`, and the Java stand-in had none; added as D-Permission above (additive).
- No Bus, no Agent service, no config-policy plugin, and no tool registry in Java: these block the five disabled cases.
- No Effect-to-JSON-Schema generator in `packages/ai` `Tool` (`toJsonSchema` throws), so the skill tool's schemas are maps (D7).
