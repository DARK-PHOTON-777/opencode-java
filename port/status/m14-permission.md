# m14: permission.ts gap closure (machines, experimental hooks, default agent catalogue)

Upstream: `opencode/packages/core/src/permission.ts`, `permission/saved.ts`, `agent.ts` and `schema/src/agent.ts`
(`Agent.Info.default`), test `opencode/packages/core/test/permission.test.ts`.

Files touched (narrow additions only):
- `packages/core/src/Permission.java`: machine case options, experimental hook seams, build-agent fallback.
- `packages/core/src/AgentInfo.java` (new): `Agent.Info.default` stand-in and `DEFAULT_ID = "build"`.
- `packages/core/test/PermissionTest.java`: 13 cases un-disabled and translated with upstream titles.
- `packages/core/src/permission/Saved.java`: unchanged (the Store seam already covers the machine approvals).

## Counts

| Test class | Test methods | Passing | Disabled (with reason) | Upstream file |
|---|---|---|---|---|
| `PermissionTest` | 49 | 45 | 4 | `permission.test.ts` |

The m13 status said 36 passing and 17 disabled. The HEAD file has 49 `@Test` methods, 17 of them `@Disabled`, so 32 were
passing before this change. The 13 enabled cases account for the difference (32 + 13 = 45).

The brief mentions 18 disabled; HEAD had 17 `@Disabled` annotations, and that is the count this change started from.

Related classes after the change (`PermissionTest`, `ToolReadTest`, `ToolShellTest`, `FileAccessTest`): 93 passing, 58
skipped, 0 failing. Baseline before the change: 80 passing, 71 skipped. The wider tool and file-access classes
(`ToolEditTest`, `ToolWriteTest`, `ToolSearchTest`, `ToolSkillTest`, `ToolReadFilesystemTest`, `FileAccessPathTest`,
`ShellTest`) show 174 passing and 6 aborted. The aborts are ShellTest Windows-only assumptions (pre-existing, unrelated).

Build: the brief's devcontainer command with `--release 21`, all tracked Java plus the four m14 files as an explicit list.

## Enabled (13)

- machine paths: `matches machine paths with the same rules as local paths`, `matches a Windows machine's file rules
  without case on any server` (both use the pure rule evaluation with `Policy.EvaluateOptions`).
- `asks for machine-specific {read,edit,external_directory} rules` (3), `refuses machine-specific {read,edit,external_directory}
  rules` (3).
- `applies default environment-file exceptions equally to local and machine paths`, `preserves global edit asks and denies`,
  `preserves global shell asks and denies`.
- `applies saved broad approvals to machine paths with normal configured deny precedence`.
- `uses build permissions when the Session agent is omitted`.

## Still disabled (4), with the reason

- `uses each paired machine's reported OS case-sensitivity across connects and transient disconnects`: needs
  `Machines.Service` (add, connect, cut) with the machine-worker fixture and `Environment.workspace` options. The rule half
  is covered by `Permission.MemoryMachines` and `Permission.evaluateOptions`, but the connect lifecycle is not ported.
- `shell scanner permission impact`: owned by the shell port (shell parse and bash/shell command resources).
- `experimental.tool.auto deny requires a fresh decision and cannot be saved or auto-settled`: its `setPolicies` calls
  feed `tool.use` and `experimental.*` config policy statements (`ManagedPolicy`), which are not ported. The hook seam
  `Permission.ToolAutoHook` is in place, but nothing supplies it in the test.
- `experimental.permission.save deny blocks saving and saved replays without prompting allowed tools`: same reason, with
  `Permission.SaveHook` as the seam.

## Implemented in this batch

1. Paired machines (Permission.java):
   - `Permission.Machines` (`caseInsensitive(machine)`, null when unknown) and `Permission.MemoryMachines` (a reported OS
     case rule, kept across disconnects).
   - `Permission.evaluateOptions(Boolean caseInsensitive, Machines)` builds `Policy.EvaluateOptions`, or null when both
     are unset.
   - `Engine.setEvaluateOptions(...)` applies the options to every evaluation, including `ask`, `allows`,
     `assertNotDenied` and auto-approval after `always`. Machine-prefixed resources (`gpu:/work/a`, `wrk_...:`) are matched
     by `Policy`, which already had that logic.
2. Experimental hooks (optional seams, Permission.java):
   - `ToolAutoHook.requiresFreshDecision(AssertInput)`: a true result turns an allow or ask into a required ask. The
     request is never saved, and metadata gets `required: true`. A hook-downgraded deny stays a deny, and with
     unattended rules it denies with the "nobody is present" message, as upstream.
   - `SaveHook.saveDenied(AssertInput)`: a true result strips `save` and skips saved-approval replay.
   - Set with `Engine.setToolAutoHook` and `Engine.setSaveHook`. Both are null by default.
3. Default agent catalogue and build fallback:
   - `AgentInfo.defaultFor(id)` has the upstream `Agent.Info.default` rules: `* -> allow`, `read *.env -> ask`,
     `read *.env.* -> ask`, `read *.env.example -> allow`.
   - A Session with no agent resolves to `AgentInfo.DEFAULT_ID` ("build"). With no build agent, it still denies.

## Differences from upstream (in addition to m13's list)

- The upstream `Agent.Info.default` has no default edit or shell rules, only the environment-file rules. `AgentInfo`
  mirrors that exactly. The edit and shell cases set their own rules.
- The upstream primary-default fallback (`selectedDefault`: configured default, then `build`, then the first selectable
  agent) is narrowed to `build`.
- `Machines` is a plain case-sensitivity function. There is no machine connect, disconnect or worker lifecycle.
- `ToolAutoHook` and `SaveHook` replace the managed-policy statements that upstream evaluates. The `tool.use` and opaque-shell
  branches of `ManagedPolicy.toolPolicy` are not ported, so only `experimental.tool.auto` is covered.
- `Permission.evaluate` and `isActionDenied` still pass no options, as before. Only the engine uses the machine options.
