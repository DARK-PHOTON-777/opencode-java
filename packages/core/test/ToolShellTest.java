package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import opencode.core.permission.Policy;
import opencode.core.shell.Result;
import opencode.core.shell.Select;
import opencode.core.tool.Runtime;
import opencode.core.tool.plugin.Shell;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-shell.test.ts (describe "ShellTool" and its nested groups). The upstream harness is a full
 * Location, Session, permission service, job service and Code Mode stack; this class drives
 * {@link Shell#execute} with a {@link Fixture} that stands in for file access and permissions.
 *
 * <p>Every upstream declaration has one method, so the count matches the 53 {@code test}/{@code it} declarations (the
 * upstream {@code for} loops expand further at run time; see port/status/m13-shell.md). A method is runnable only when
 * the case exercises the foreground path with the fixture; the others are {@code @Disabled} with the upstream module
 * they need, and their bodies are not translated.
 */
@DisplayName("ShellTool")
public final class ToolShellTest {

    static final String SESSION = "ses_shell_tool_test";
    static final String PERMISSION_NEEDS = "needs: packages/core/src/permission.ts, permission/saved.ts and agent permission rules";
    static final String BACKGROUND_NEEDS = "needs: packages/core/src/job.ts (background jobs and notices)";
    static final String CODEMODE_NEEDS = "needs: packages/core/src/codemode (Code Mode execute and durable phases)";
    static final String DAEMON_NEEDS = "needs: packages/core/src/persistent-pty.ts and shell.ts daemon (out of scope)";
    static final String FILEACCESS_NEEDS = "needs: packages/core/src/file-access.ts (external-directory resolution)";
    static final String AUTOMATION_NEEDS = "needs: packages/core/src/automation/ (automation tool context)";
    static final String TRACER_NEEDS = "needs: effect4j Tracer (span annotations; no tracer in effect4j)";
    static final String PROGRESS_NEEDS = "needs: packages/core/src/tool/runtime.ts progress callbacks (ctx.progress)";
    static final String CANCEL_NEEDS = "needs: packages/core/src/tool/runtime.ts cancel/interrupt path (user stop)";

    /** The fixture's permission service: records each request, and fails the one whose action is {@code denyAction}. */
    static final class Fixture implements AutoCloseable {
        final Path root;
        final Path active;
        final Path outside;
        final List<Permission.AssertInput> assertions = new ArrayList<>();
        String denyAction;
        java.util.function.Consumer<Permission.AssertInput> afterPermission = input -> {};
        final Shell.Dependencies deps;

        Fixture(Path root) {
            this.root = root;
            this.active = root.resolve("active");
            this.outside = root.resolve("outside");
            try {
                Files.createDirectories(active);
                Files.createDirectories(outside);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            FileAccess.Environment env = new FileAccess.Environment(null);
            FileAccess.Target workdir = new FileAccess.Target(active.toString(), active.toString(), env);
            FileAccess.Service access = new FileAccess.Service() {
                @Override
                public Effect<FileAccess.Target, Object> resolve(String path, String kind) {
                    return Effect.succeed(new FileAccess.Target(path, path, env));
                }

                @Override
                public Effect<Void, Object> authorizeExternal(List<FileAccess.Target> targets, FileAccess.Invocation context) {
                    return Effect.succeed(null);
                }

                @Override
                public Effect<FileAccess.Target, Object> locate(String path) {
                    return Effect.succeed(new FileAccess.Target(path, path, env));
                }
            };
            Permission.Service permission = new Permission.Service() {
                @Override
                public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
                    assertions.add(input);
                    afterPermission.accept(input);
                    if (input.action().equals(denyAction)) {
                        return Effect.fail(new Permission.BlockedError(List.of(), input.action(), input.resources()));
                    }
                    return Effect.succeed(null);
                }

                @Override
                public Effect<Boolean, Object> allows(Permission.AssertInput input) {
                    return Effect.succeed(!input.action().equals(denyAction));
                }
            };
            String shellName = Select.resolve(new Select.ResolveInput("config"));
            this.deps = new Shell.Dependencies(access, permission, workdir,
                    new opencode.core.Shell(root.resolve("shell-output")), shellName, Policy.empty, active.toString(),
                    System.getProperty("user.home"),
                    ctx -> new FileAccess.Invocation(SESSION, "call-shell"));
        }

        /** Runs the tool's foreground execute as the model's call would. */
        Exit<Shell.ToolResult, Object> run(String command, String workdir, Long timeout) {
            return T.exit(Shell.execute(deps, new Shell.Input(command, workdir, timeout, null),
                    new FileAccess.Invocation(SESSION, "call-shell")));
        }

        Exit<Shell.ToolResult, Object> run(String command) {
            return run(command, null, null);
        }

        @Override
        public void close() {
            // The directory is removed by the Tmp handle that owns it.
        }
    }

    static String text(Shell.ToolResult result, int index) {
        return (String) result.content().get(index);
    }

    static Shell.ToolResult value(Exit<Shell.ToolResult, Object> exit) {
        expect(exit).toBeInstanceOf(Exit.Success.class);
        return ((Exit.Success<Shell.ToolResult, Object>) exit).value();
    }

    static Object failure(Exit<Shell.ToolResult, Object> exit) {
        expect(exit).toBeInstanceOf(Exit.Failure.class);
        return ((Exit.Failure<Shell.ToolResult, Object>) exit).error();
    }

    static String failureMessage(Exit<Shell.ToolResult, Object> exit) {
        Object error = failure(exit);
        return error instanceof Runtime.Failure f ? f.message() : String.valueOf(error);
    }

    static String overflow(int bytes) {
        return "printf output-start; head -c " + bytes + " /dev/zero | tr '\\0' 'x'; printf output-end";
    }

    /** Writes {@code contents} to a file and runs {@code cat} on it, as upstream's {@code truncatedText} does. */
    static String truncatedText(Fixture f, String contents, String callID) throws IOException {
        Path file = f.root.resolve(callID + ".txt");
        Files.write(file, contents.getBytes(StandardCharsets.UTF_8));
        Shell.ToolResult result = value(f.run("cat '" + file + "'"));
        expect(result.metadata()).toBeDefined();
        expect(result.metadata().get("truncated")).toBe(true);
        expect(result.metadata().get("exit")).toBe(0);
        return text(result, 0);
    }

    // ---------------------------------------------------------------- scanner permissions (describe 1)

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("declarations reuse approvals while substitutions retain reject/once/always behavior")
    void declarationsReuseApprovals() {}

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("unanalyzable commands run under allow-all rules")
    void unanalyzableRunUnderAllowAll() {}

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("unanalyzable commands are denied when a shell deny rule could be bypassed")
    void unanalyzableDeniedWhenDenyRuleCouldBeBypassed() {}

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("unanalyzable commands ask for the exact command and any directory without saving")
    void unanalyzableAskForExactCommand() {}

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("pipeline redirect keeps the redirect target visible to exact approval and denial")
    void pipelineRedirectVisible() {}

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("external-directory rejection stops execution before a workspace marker is written")
    void externalDirectoryRejectionStopsExecution() {}

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("a numeric symlink operand still reaches outside without an external-directory prompt")
    void numericSymlinkOperand() {}

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("a continued directory operand resolves to the destination and enforces external-directory deny")
    void continuedDirectoryOperand() {}

    // ---------------------------------------------------------------- conditional process substitution (describe 2)

    @Test
    @Disabled(PERMISSION_NEEDS)
    @DisplayName("a nested deny prevents the substitution from running")
    void nestedDenyPreventsSubstitution() {}

    @Test
    @Disabled(PERMISSION_NEEDS + "; loops over reject and always (bash >= 4.4 for wait)")
    @DisplayName("conditional substitutions respect ${reply}")
    void conditionalSubstitutionsRespectReply() {}

    // ---------------------------------------------------------------- compound syntax approval (describe 3)

    @Test
    @Disabled(PERMISSION_NEEDS + "; loops over zsh and bash fixtures")
    @DisplayName("${fixture.shell}: ${fixture.command}")
    void compoundSyntaxApproval() {}

    // ---------------------------------------------------------------- ordinary shell syntax (describe 4)

    @Test
    @Disabled(PERMISSION_NEEDS + "; loops over bash and zsh fixtures")
    @DisplayName("${shell}: ${fixture.name} reuses existing approvals")
    void ordinarySyntaxReusesApprovals() {}

    @Test
    @Disabled(PERMISSION_NEEDS + "; loops over bash and zsh")
    @DisplayName("${shell}: a loop body deny prevents execution")
    void loopBodyDenyPreventsExecution() {}

    @Test
    @Disabled(PERMISSION_NEEDS + "; needs a PowerShell binary")
    @DisplayName("PowerShell: ordinary syntax reuses approvals: ${command}")
    void powerShellOrdinarySyntaxReusesApprovals() {}

    @Test
    @Disabled(PERMISSION_NEEDS + "; needs a PowerShell binary")
    @DisplayName("PowerShell: always allow covers repeat execution and preserves exact deny: ${command}")
    void powerShellAlwaysAllowCoversRepeats() {}

    // ---------------------------------------------------------------- ShellTool (describe 5)

    @Test
    @Disabled(CODEMODE_NEEDS)
    @DisplayName("keeps a CodeMode shell result's exit code and output path when the execute output is truncated")
    void codeModeKeepsExitCodeWhenTruncated() {}

    @Test
    @DisplayName("resolves a relative workdir from the active Location")
    void resolvesRelativeWorkdir() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            Files.createDirectories(f.active.resolve("src"));
            Shell.ToolResult result = value(f.run("pwd", "src", null));
            expect(text(result, 0).contains(f.active.resolve("src").toRealPath().toString())).toBeTrue();
        }
    }

    @Test
    @DisplayName("reports a missing workdir")
    void reportsMissingWorkdir() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            // The fixture's file access resolves any path, so the missing directory is reported by validation.
            expect(failureMessage(f.run("pwd", "missing", null)))
                    .toBe("Working directory does not exist: " + f.active.resolve("missing"));
        }
    }

    @Test
    @DisplayName("permissions compound commands separately")
    void permissionsCompoundCommandsSeparately() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            value(f.run("printf one && printf two"));
            expect(f.assertions).toHaveLength(1);
            expect(f.assertions.get(0).resources()).toEqual(List.of("printf one", "printf two"));
            expect(f.assertions.get(0).save()).toEqual(List.of("printf *", "printf *"));
        }
    }

    @Test
    @DisplayName("captures stderr-only and mixed stdout/stderr output")
    void capturesStderrAndMixedOutput() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            Shell.ToolResult stderr = value(f.run("printf 'stderr only' >&2"));
            expect(stderr.metadata().get("exit")).toBe(0);
            expect(stderr.metadata().get("truncated")).toBe(false);
            expect(text(stderr, 0)).toBe("stderr only");
            Shell.ToolResult mixed = value(f.run("printf stdout; sleep 0.05; printf stderr >&2"));
            expect(mixed.metadata().get("exit")).toBe(0);
            expect(mixed.metadata().get("truncated")).toBe(false);
            expect(text(mixed, 0).contains("stdout")).toBeTrue();
            expect(text(mixed, 0).contains("stderr")).toBeTrue();
        }
    }

    @Test
    @DisplayName("rejects a workdir that stops being a directory during approval")
    void rejectsWorkdirThatStopsBeingDirectory() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            Path workdir = f.active.resolve("src");
            Files.createDirectories(workdir);
            f.afterPermission = input -> {
                if (!input.action().equals("shell")) return;
                try {
                    deleteTree(workdir);
                    Files.writeString(workdir, "not a directory");
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            };
            Exit<Shell.ToolResult, Object> settled = f.run("pwd", "src", null);
            expect(failureMessage(settled)).toBe("Working directory is not a directory: " + workdir);
            expect(f.assertions.stream().map(Permission.AssertInput::action).toList()).toEqual(List.of("shell"));
        }
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        if (Files.isDirectory(p)) {
            try (var s = Files.list(p)) {
                for (Path c : s.toList()) deleteTree(c);
            }
        }
        Files.delete(p);
    }

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("deduplicates external directory approvals across workdir and directory-change commands")
    void deduplicatesExternalDirectoryApprovals() {}

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("approves an expanded external home directory")
    void approvesExpandedExternalHome() {}

    @Test
    @Disabled(FILEACCESS_NEEDS)
    @DisplayName("does not execute after external-directory or shell denial")
    void doesNotExecuteAfterDenial() {}

    @Test
    @Disabled(DAEMON_NEEDS)
    @DisplayName("asks for malformed syntax across channels without partial execution")
    void asksForMalformedSyntaxAcrossChannels() {}

    @Test
    @Disabled(PERMISSION_NEEDS + "; loops over shells")
    @DisplayName("preserves arithmetic and directory permissions in ${shell}")
    void preservesArithmeticAndDirectoryPermissions() {}

    @Test
    @DisplayName("puts the exit status after the truncation marker when overflowing output fails")
    void exitStatusAfterTruncationMarker() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            Shell.ToolResult settled = value(f.run(overflow(opencode.core.Shell.MAX_BYTES + 1024) + " && exit 3"));
            expect(settled.metadata().get("exit")).toBe(3);
            expect(settled.metadata().get("truncated")).toBe(true);
            String fullPath = (String) settled.output().get("fullOutputPath");
            expect(settled.output().get("output").toString().contains("full output saved to " + fullPath + "]")).toBeTrue();
            expect(settled.output().get("exitCode")).toBe(3);
            expect(settled.content().get(1)).toBe("Exit code: 3");
            Pattern shape = Pattern.compile("(?s)^output-start.*\\n\\n\\[part of line 1 of 1 cut \\(1 KB\\); full output saved to [^\\]]+\\]\\n\\n.*output-end$");
            expect(shape.matcher(text(settled, 0)).matches()).toBeTrue();
        }
    }

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("moves a foreground timeout to the background and delivers its original process result once")
    void movesForegroundTimeoutToBackground() {}

    @Test
    @DisplayName("returns a fast foreground result directly")
    void returnsFastForegroundResult() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            Shell.ToolResult result = value(f.run("printf hello", null, 10_000L));
            expect(result.metadata().get("status")).toBe("completed");
            expect(result.metadata().get("exit")).toBe(0);
            expect(result.content()).toEqual(List.of("hello"));
        }
    }

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("preserves a timeout-promoted command's eventual failure")
    void preservesTimeoutPromotedFailure() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("treats a foreground timeout of zero as the default timeout")
    void treatsZeroTimeoutAsDefault() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("still cancels a timeout-promoted shell through its existing job handle")
    void stillCancelsTimeoutPromotedShell() {}

    @Test
    @Disabled("needs: packages/core/src/shell.ts retention and release (eviction bookkeeping of the daemon-aware shell service)")
    @DisplayName("releases a foreground call's shell once the call reads its result")
    void releasesForegroundShell() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("releases a background call's shell once its notice is sent")
    void releasesBackgroundShell() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("releases a cancelled background job's shell, so eviction still bounds retained shells")
    void releasesCancelledBackgroundShell() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("still emits a cancelled notice for non-worker sessions torn down via Job.cancelSession")
    void emitsCancelledNoticeForNonWorkerSessions() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("suppresses background cancel notices for worker sessions torn down via Job.cancelSession")
    void suppressesCancelNoticesForWorkerSessions() {}

    @Test
    @Disabled(AUTOMATION_NEEDS)
    @DisplayName("stops an automation's command at its timeout and fails the call")
    void stopsAutomationCommandAtTimeout() {}

    @Test
    @Disabled(AUTOMATION_NEEDS)
    @DisplayName("keeps an automation's command out of reach of the session's move to the background")
    void keepsAutomationCommandOutOfReach() {}

    @Test
    @DisplayName("keeps whole lines at both ends so the truncation note counts only whole lines")
    void keepsWholeLinesAtBothEnds() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < 10; i++) lines.add(padEnd(String.valueOf(i + 1), 10 * 1024));
            String text = truncatedText(f, String.join("\n", lines) + "\n", "call-long-lines");
            expect(text.startsWith(lines.get(0) + "\n" + lines.get(1) + "\n\n[lines 3-8 of 10 cut (60 KB); full output saved to ")).toBeTrue();
            expect(text.endsWith("]\n\n" + lines.get(8) + "\n" + lines.get(9))).toBeTrue();
        }
    }

    @Test
    @DisplayName("keeps the start and end of a single long line")
    void keepsStartAndEndOfSingleLine() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            String text = truncatedText(f, "head\n" + "x".repeat(200 * 1024), "call-long-line");
            expect(text.startsWith("head\n" + "x".repeat(opencode.core.Shell.MAX_BYTES / 2 - 5) + "\n\n[part of line 2 of 2 cut (150 KB); ")).toBeTrue();
            expect(text.endsWith("]\n\n" + "x".repeat(opencode.core.Shell.MAX_BYTES / 2))).toBeTrue();
        }
    }

    @Test
    @DisplayName("cuts both ends on whole UTF-8 characters")
    void cutsBothEndsOnWholeCharacters() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            // Each euro sign straddles a cut: the start ends on its first byte, the end starts on its last two.
            String contents = "a".repeat(opencode.core.Shell.MAX_BYTES / 2 - 1) + "€b€" + "c".repeat(opencode.core.Shell.MAX_BYTES / 2 - 2);
            String text = truncatedText(f, contents, "call-utf8-cut");
            expect(text.startsWith("a".repeat(opencode.core.Shell.MAX_BYTES / 2 - 1) + "\n\n[part of line 1 of 1 cut (7 bytes); ")).toBeTrue();
            expect(text.endsWith("]\n\n" + "c".repeat(opencode.core.Shell.MAX_BYTES / 2 - 2))).toBeTrue();
        }
    }

    @Test
    @DisplayName("numbers lines exactly when the line limit truncates")
    void numbersLinesExactly() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < 2500; i++) lines.add("line " + (i + 1));
            String text = truncatedText(f, String.join("\n", lines) + "\n", "call-many-lines");
            expect(text.startsWith("line 1\n")).toBeTrue();
            expect(text.contains("line 1000\n\n[lines 1001-1500 of 2500 cut (5 KB); full output saved to ")).toBeTrue();
            expect(text.endsWith("]\n\nline 1501\n" + String.join("\n", lines.subList(1501, lines.size())))).toBeTrue();
        }
    }

    static String padEnd(String s, int width) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) sb.append('x');
        return sb.toString();
    }

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("reports the shell ID for a running command")
    void reportsShellIdForRunningCommand() {}

    @Test
    @Disabled(PROGRESS_NEEDS)
    @DisplayName("reports shell ID progress once")
    void reportsShellIdProgressOnce() {}

    @Test
    @Disabled(TRACER_NEEDS)
    @DisplayName("names the tool call and background on the spans of the shell it starts")
    void namesToolCallOnSpans() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("preserves a background command's non-zero exit")
    void preservesBackgroundNonZeroExit() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("persists a silent command that finishes before backgrounding")
    void persistsSilentCommandBeforeBackgrounding() {}

    @Test
    @Disabled(BACKGROUND_NEEDS)
    @DisplayName("updates and clears a running shell timeout")
    void updatesAndClearsRunningTimeout() {}

    @Test
    @DisplayName("words the status as an exit code")
    void wordsStatusAsExitCode() {
        expect(Result.notice(new Result.Output("", false, 0, null, null, null))).toBeNull();
        expect(Result.notice(new Result.Output("", false, 7, null, null, null))).toBe("Exit code: 7");
        expect(Result.notice(new Result.Output("", false, 143, null, null, null))).toBe("Exit code: 143");
        expect(Result.notice(new Result.Output("", false, null, "SIGTERM", null, null))).toBe("Exit code: 143 (SIGTERM)");
        expect(Result.notice(new Result.Output("", false, null, "SIGKILL", null, null))).toBe("Exit code: 137 (SIGKILL)");
        expect(Result.notice(new Result.Output("", false, null, "SIGNOPE", null, null))).toBe("Exit code: unknown");
        expect(Result.notice(new Result.Output("", false, null, "SIGTERM", Boolean.TRUE, null), 120_000L)).toBe(
                "Command timed out after 120 seconds. If it needs longer and isn't waiting for input, rerun with a larger timeout.\nExit code: 143 (SIGTERM)");
        expect(Result.notice(new Result.Output("", false, null, null, Boolean.TRUE, null))).toBe(
                "Command timed out. If it needs longer and isn't waiting for input, rerun with a larger timeout.\nExit code: unknown");
    }

    @Test
    @Disabled(CODEMODE_NEEDS)
    @DisplayName("settles a shell terminated by an external signal")
    void settlesShellTerminatedByExternalSignal() {}

    @Test
    @Disabled(CANCEL_NEEDS)
    @DisplayName("ends a call the user stopped before its command started, without starting it")
    void endsStoppedCallWithoutStarting() {}

    @Test
    @Disabled(CANCEL_NEEDS)
    @DisplayName("lets an execute.after hook replace a stopped call's failure")
    void letsHookReplaceStoppedFailure() {}

    /** Keeps {@link Map} and {@link Effect} imports used by the fixture types above. */
    static Map<String, Object> none() {
        return Map.of();
    }

    static Path unused() {
        return Paths.get(".");
    }
}
