# m14: shell tool tests, permission and external-directory cases un-disabled

Upstream: `opencode/packages/core/test/tool-shell.test.ts` (53 declarations; the `for` loops expand at run time).
Java: `packages/core/test/ToolShellTest.java`. No non-test file was edited, and nothing was committed.

Result (Linux, container `opencode-java-dev`, `--release 21`, explicit file list): **53 found, 24 passing, 0 failing,
29 skipped (`@Disabled` with a reason)**. m13 had 12 passing and 41 disabled; this batch enables 12 more.

| Test path | Java test | Status |
|---|---|---|
| core/test/tool-shell.test.ts | packages/core/test/ToolShellTest.java | partial(29 disabled) |

## What changed in the test

- `Fixture.scanner(root, shell)`: the permission cases run against the real `Permission.Engine`. Agent rules come from
  `MemoryAgents` (default agent `build`, empty rules as upstream `withScanner`), approvals from `Saved.Memory`, and each
  prompt is answered from a scripted reply list. A prompt with no scripted reply is rejected, so a case fails rather than hangs.
  The asker checks, as upstream does, that the request is the only pending one for the session and that the marker is not yet written.
- The session's policy (`Shell.Dependencies.policy`) is built per run from the agent's current rules, standing in for
  upstream's effective policy. The recording fixture still passes `Policy.empty`.
- `withShell(shell, body)` sets `Select.envShell` for bash, zsh and sh cases, then resets it.
- Denials are asserted on the Java failure (`Permission.BlockedError`, message `Permission denied: <action>`) where
  upstream checks `status: "error"`. A user rejection is `Exit.Die` with a `Permission.DeclinedError` defect, which
  matches upstream's `Cause.isDieReason` check.
- Upstream `for` loops inside one declaration run inside its one Java method (`conditionalSubstitutionsRespectReply`,
  `compoundSyntaxApproval`, `ordinarySyntaxReusesApprovals`, `loopBodyDenyPreventsExecution`). Missing shells use `Assumptions`.

## Enabled (12 new, all pass)

- `declarations reuse approvals while substitutions retain reject/once/always behavior`
- `unanalyzable commands run under allow-all rules`
- `unanalyzable commands are denied when a shell deny rule could be bypassed`
- `unanalyzable commands ask for the exact command and any directory without saving`
- `pipeline redirect keeps the redirect target visible to exact approval and denial`
- `a numeric symlink operand still reaches outside without an external-directory prompt`
- `a nested deny prevents the substitution from running` (bash)
- `conditional substitutions respect ${reply}` (reject, always; bash)
- `${fixture.shell}: ${fixture.command}` (zsh, bash)
- `${shell}: ${fixture.name} reuses existing approvals` (bash, zsh; 3 fixtures each)
- `${shell}: a loop body deny prevents execution` (bash, zsh)
- `does not execute after external-directory or shell denial`

## Still disabled (29), with the reason

Blocked by `shell/Permissions.java` (5), see the first required change below:
- `external-directory rejection stops execution before a workspace marker is written`
- `a continued directory operand resolves to the destination and enforces external-directory deny`
- `deduplicates external directory approvals across workdir and directory-change commands`
- `approves an expanded external home directory`
- `preserves arithmetic and directory permissions in ${shell}`

Need background or timeout promotion in `Shell.java` (13). `Shell.execute` is foreground-only (m13 D1/D3), so no
Job is created and no shell ID or PID is returned. The second required change below covers these:
- `moves a foreground timeout to the background and delivers its original process result once`
- `preserves a timeout-promoted command's eventual failure`
- `treats a foreground timeout of zero as the default timeout`
- `still cancels a timeout-promoted shell through its existing job handle`
- `reports the shell ID for a running command`
- `preserves a background command's non-zero exit`
- `persists a silent command that finishes before backgrounding`
- `updates and clears a running shell timeout`
- `releases a background call's shell once its notice is sent`
- `releases a cancelled background job's shell, so eviction still bounds retained shells`
- `still emits a cancelled notice for non-worker sessions torn down via Job.cancelSession`
- `suppresses background cancel notices for worker sessions torn down via Job.cancelSession`
- `settles a shell terminated by an external signal`

Need the Shell service (`list`, `get`, retention) or the cancel path (3):
- `releases a foreground call's shell once the call reads its result` (`shell.ts` retention and release)
- `ends a call the user stopped before its command started, without starting it` (a cancel effect on the call, see the third change)
- `lets an execute.after hook replace a stopped call's failure` (the same cancel path, plus `execute.after`)

Other modules not ported (5):
- `keeps a CodeMode shell result's exit code and output path when the execute output is truncated` (`codemode`)
- `stops an automation's command at its timeout and fails the call` and `keeps an automation's command out of reach of the session's move to the background` (`automation/`)
- `reports shell ID progress once` (`ctx.progress`; `tool/runtime.ts`)
- `names the tool call and background on the spans of the shell it starts` (no effect4j tracer)

Environment or configuration (3):
- `PowerShell: ordinary syntax reuses approvals: ${command}` and `PowerShell: always allow covers repeat execution and preserves exact deny: ${command}`:
  `pwsh` is not in the container. Upstream skips these off Windows without it.
- `asks for malformed syntax across channels without partial execution`: needs the per-channel plugin registration
  (`app.channel` local/dev/latest), which `tool/plugin/Shell.java` does not model, and the daemon.

## Required changes to non-test files (not made, per the brief)

1. `packages/core/src/shell/Permissions.java`, `externalDirectoryRequest`: for a directory operand the pattern must be the
   directory itself (`<dir>/*`). The code takes the target's parent, so `cd <outside>` gives `<parent>/*` where upstream
   gives `<outside>/*`. Use the target's kind (directory or file) and take the parent only for file operands. This unblocks
   the 5 external-directory cases above. The shell-level tests expect the real path of the operand (`toRealPath`), which
   the stand-in does not resolve, but `/tmp` is not a symlink here.
2. `packages/core/src/Shell.java` and `packages/core/src/tool/plugin/Shell.java`: background and timeout promotion. `execute`
   must honour `background` and promote a timed-out foreground command to a `Job` (`Job.make` over `Sql.Memory`), return
   `shellID` and `pid`, and expose `list`, `get`, `wait` and release on the shell service. This unblocks the 13 background
   cases and `releases a foreground call's shell`, once retention is in place.
3. `Shell.Input` plus `tool/plugin/Shell.java`: a cancel effect on the call, so a call stopped before its command starts ends
   with `Command interrupted by the user before it started.` and runs nothing. This unblocks the 2 cancel cases.

No `Permission.java` change is needed for the permission cases. The engine already covers them (`AgentInfo`, `Saved.Memory`,
the asker, and `Policy` per run).
