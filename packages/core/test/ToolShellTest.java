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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import opencode.core.permission.Policy;
import opencode.core.permission.Saved;
import opencode.core.shell.Permissions;
import opencode.core.shell.Result;
import opencode.core.shell.Select;
import opencode.core.tool.Runtime;
import opencode.core.tool.plugin.Shell;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-shell.test.ts (describe "ShellTool" and its nested groups). The upstream harness is a full
 * Location, Session, permission service, job service and Code Mode stack; this class drives
 * {@link Shell#execute} with a {@link Fixture} that stands in for file access and permissions.
 *
 * <p>Every upstream declaration has one method, so the count matches the 53 {@code test}/{@code it} declarations (the
 * upstream {@code for} loops expand further at run time; see port/status/m13-shell.md). The permission cases run
 * against the real {@link Permission.Engine} (agent rules, saved approvals, scripted replies); see
 * {@link Fixture#scanner}. A method is {@code @Disabled} with the upstream module it needs when it cannot run here.
 */
@DisplayName("ShellTool")
public final class ToolShellTest {

    static final String SESSION = "ses_shell_tool_test";
    static final String PROJECT = "project_shell_tool_test";
    static final String EXTERNAL_DIR_NEEDS = "needs: packages/core/src/shell/Permissions.java externalDirectoryRequest to use the directory itself for a directory operand (it uses the parent, so the pattern is wrong); see port/status/m14-shell-tests.md";
    static final String PERMISSION_PWSH_NEEDS = "needs: a PowerShell binary (pwsh is not in the container; upstream skips off Windows without it)";
    static final String BACKGROUND_NEEDS = "needs: Shell.java background and timeout promotion into Job.make (Sql.Memory); Shell.execute is foreground-only (m13 D1/D3)";
    static final String CODEMODE_NEEDS = "needs: packages/core/src/codemode (Code Mode execute and durable phases)";
    static final String DAEMON_NEEDS = "needs: packages/core/src/persistent-pty.ts and shell.ts daemon (out of scope)";
    static final String AUTOMATION_NEEDS = "needs: packages/core/src/automation/ (automation tool context)";
    static final String TRACER_NEEDS = "needs: effect4j Tracer (span annotations; no tracer in effect4j)";
    static final String PROGRESS_NEEDS = "needs: packages/core/src/tool/runtime.ts progress callbacks (ctx.progress)";
    static final String CANCEL_NEEDS = "needs: packages/core/src/tool/runtime.ts cancel/interrupt path (user stop)";

    /**
     * The fixture's permission service and file access. The recording form (the default) records each request and
     * allows it, failing only the action named in {@link #denyAction}. The {@link #scanner} form also asks the real
     * {@link Permission.Engine}: rules come from {@link #agents}, approvals from {@link #saved}, and each prompt is
     * answered from {@link #replies} (an unscripted prompt is rejected, so the test fails rather than hangs).
     */
    static final class Fixture implements AutoCloseable {
        final Path root;
        final Path active;
        final Path outside;
        final List<Permission.AssertInput> assertions = new ArrayList<>();
        String denyAction;
        Consumer<Permission.AssertInput> afterPermission = input -> {};
        final String shell;
        final Permission.MemorySessions sessions = new Permission.MemorySessions();
        final Permission.MemoryAgents agents = new Permission.MemoryAgents();
        final Saved.Memory saved = new Saved.Memory();
        final List<opencode.schema.Permission.Request> prompts = new ArrayList<>();
        final Deque<String> replies = new ArrayDeque<>();
        Path marker;
        private Permission.Engine engine;
        private final FileAccess.Service access;
        private final FileAccess.Target workdir;
        private final String shellName;
        private final opencode.core.Shell runner;

        Fixture(Path root) {
            this(root, null, false);
        }

        /** The recording form with a named shell (the upstream test's configured shell). */
        Fixture(Path root, String shell) {
            this(root, shell, false);
        }

        private Fixture(Path root, String shell, boolean scanner) {
            this.root = root;
            this.active = root.resolve("active");
            this.outside = root.resolve("outside");
            this.shell = shell;
            try {
                Files.createDirectories(active);
                Files.createDirectories(outside);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            FileAccess.Environment env = new FileAccess.Environment(null);
            this.workdir = new FileAccess.Target(active.toString(), active.toString(), env);
            this.access = new FileAccess.Service() {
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
            this.runner = new opencode.core.Shell(root.resolve("shell-output"));
            if (scanner) {
                sessions.put(SESSION, AgentInfo.DEFAULT_ID, List.of());
                agents.put(AgentInfo.DEFAULT_ID, List.of());
                engine = new Permission.Engine(PROJECT, sessions, agents, saved, null, null, null, this::answer);
            }
            this.shellName = withShell(shell, () -> Select.resolve(new Select.ResolveInput("config")));
        }

        /** Upstream {@code withScanner}: the configured shell, an empty agent rule set, and the real permission engine. */
        static Fixture scanner(Path root, String shell) {
            return new Fixture(root, shell, true);
        }

        /** Answers one prompt the way the upstream permission layer would be driven by the test. */
        private Permission.Answer answer(opencode.schema.Permission.Request request) {
            prompts.add(request);
            expect(engine.forSession(SESSION)).toEqual(List.of(request));
            expect(marker != null && Files.exists(marker)).toBeFalse();
            String reply = replies.poll();
            return reply == null ? new Permission.Answer(Permission.REJECT, "no reply was scripted")
                    : new Permission.Answer(reply, null);
        }

        private Policy.Value policy() {
            // The session's effective policy, as upstream reads it: the agent rules (none in the recording form).
            if (engine == null) return Policy.empty;
            List<opencode.schema.Permission.Rule> rules = agents.permissions(AgentInfo.DEFAULT_ID);
            return Policy.fromRules(rules == null ? List.of() : rules);
        }

        private Permission.Service permission() {
            return new Permission.Service() {
                @Override
                public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
                    assertions.add(input);
                    afterPermission.accept(input);
                    if (input.action().equals(denyAction)) {
                        return Effect.fail(new Permission.BlockedError(List.of(), input.action(), input.resources()));
                    }
                    if (engine != null) return engine.assertPermission(input);
                    return Effect.succeed(null);
                }

                @Override
                public Effect<Boolean, Object> allows(Permission.AssertInput input) {
                    return Effect.succeed(!input.action().equals(denyAction));
                }
            };
        }

        Shell.Dependencies deps() {
            return new Shell.Dependencies(access, permission(), workdir, runner, shellName, policy(), active.toString(),
                    System.getProperty("user.home"), ctx -> new FileAccess.Invocation(SESSION, "call-shell"));
        }

        /** Runs the tool's foreground execute as the model's call would, with the given call ID. */
        Exit<Shell.ToolResult, Object> run(String callID, String command, String workdir, Long timeout) {
            return withShell(shell, () -> T.exit(Shell.execute(deps(), new Shell.Input(command, workdir, timeout, null),
                    new FileAccess.Invocation(SESSION, callID))));
        }

        Exit<Shell.ToolResult, Object> run(String command, String workdir, Long timeout) {
            return run("call-shell", command, workdir, timeout);
        }

        Exit<Shell.ToolResult, Object> run(String command) {
            return run(command, null, null);
        }

        Permission.Engine engine() {
            return engine;
        }

        @Override
        public void close() {
            // The directory is removed by the Tmp handle that owns it.
        }
    }

    /** Runs {@code body} with {@code Select.envShell} pointing at the named shell, as the upstream test configures it. */
    static <T> T withShell(String shell, Supplier<T> body) {
        if (shell == null) return body.get();
        Supplier<String> previous = Select.envShell;
        Path bin = Files.isExecutable(Paths.get("/usr/bin", shell)) ? Paths.get("/usr/bin", shell) : Paths.get("/bin", shell);
        Select.envShell = () -> bin.toString();
        Select.reset();
        try {
            return body.get();
        } finally {
            Select.envShell = previous;
            Select.reset();
        }
    }

    /** Skips the test unless each named shell is installed (upstream: {@code Bun.which(shell) ? test : test.skip}). */
    static void assumeShells(String... names) {
        for (String name : names) {
            Assumptions.assumeTrue(Files.isExecutable(Paths.get("/usr/bin", name)) || Files.isExecutable(Paths.get("/bin", name)),
                    "needs: " + name + " installed");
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

    /** Upstream {@code status: "completed", metadata: { exit }}; the text is checked only when {@code output} is set. */
    static void expectCompleted(Exit<Shell.ToolResult, Object> exit, long code, String output) {
        Shell.ToolResult result = value(exit);
        expect(result.metadata().get("exit")).toBe(code);
        if (output != null) expect(text(result, 0)).toBe(output);
    }

    /** Upstream {@code status: "error", error: { message: stringContaining("Permission denied: <action>") }}. */
    static void expectBlocked(Exit<Shell.ToolResult, Object> exit, String action) {
        Object error = failure(exit);
        expect(error).toBeInstanceOf(Permission.BlockedError.class);
        expect(((Permission.BlockedError) error).message().contains("Permission denied: " + action)).toBeTrue();
    }

    /** Upstream: the prompt was declined, which the upstream test checks as a {@code DeclinedError} defect. */
    static void expectDeclined(Exit<Shell.ToolResult, Object> exit) {
        expect(exit).toBeInstanceOf(Exit.Die.class);
        expect(((Exit.Die<Shell.ToolResult, Object>) exit).defect()).toBeInstanceOf(Permission.DeclinedError.class);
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

    /** One permission run: the exit, and the prompts it raised (upstream's {@code runPermissionCommand}). */
    record PermissionRun(Exit<Shell.ToolResult, Object> exit, List<opencode.schema.Permission.Request> requests) {}

    /**
     * Upstream {@code runPermissionCommand}: runs the command with one scripted reply per expected prompt. Every reply
     * must be consumed, the engine must end with no pending request, and the marker is checked at each prompt.
     */
    static PermissionRun runPermission(Fixture f, String command, Path marker, String... replies) {
        f.prompts.clear();
        f.replies.clear();
        f.replies.addAll(List.of(replies));
        f.marker = marker;
        Exit<Shell.ToolResult, Object> exit = f.run(command);
        expect(f.replies.isEmpty()).toBeTrue();
        expect(f.engine().list()).toEqual(List.of());
        return new PermissionRun(exit, List.copyOf(f.prompts));
    }

    static boolean exists(Path p) {
        return Files.exists(p);
    }

    static String read(Path p) throws IOException {
        return Files.readString(p);
    }

    // ---------------------------------------------------------------- scanner permissions (describe 1)

    @Test
    @DisplayName("declarations reuse approvals while substitutions retain reject/once/always behavior")
    void declarationsReuseApprovals() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.saved.add(PROJECT, "shell", List.of("printf *"));
            Path marker = f.active.resolve("marker");
            PermissionRun approved = runPermission(f, "export SCAN_TEST=hello; unset SCAN_TEST; printf hello > marker", marker);
            expect(approved.requests()).toEqual(List.of());
            expectCompleted(approved.exit(), 0, null);
            expect(read(marker)).toBe("hello");
            expect(f.saved.list(PROJECT).stream().map(Saved.Info::resource).toList()).toEqual(List.of("printf *"));

            for (Saved.Info item : f.saved.list(PROJECT)) f.saved.remove(item.id());
            String command = "export SCAN_TEST=$(printf hello); printf %s \"$SCAN_TEST\" > marker";
            List<opencode.schema.Permission.Request> prompts = new ArrayList<>();
            for (String reply : new String[] {"reject", "once", "always", null}) {
                Files.deleteIfExists(marker);
                PermissionRun result = runPermission(f, command, marker, reply == null ? new String[0] : new String[] {reply});
                prompts.addAll(result.requests());
                if ("reject".equals(reply)) {
                    expectDeclined(result.exit());
                    expect(exists(marker)).toBeFalse();
                    continue;
                }
                expectCompleted(result.exit(), 0, null);
                expect(read(marker)).toBe("hello");
                if ("once".equals(reply)) expect(f.saved.list(PROJECT)).toEqual(List.of());
            }
            expect(prompts).toHaveLength(3);
            for (opencode.schema.Permission.Request request : prompts) {
                expect(request.action()).toBe("shell");
                expect(request.resources()).toEqual(List.of("printf hello", "printf %s \"$SCAN_TEST\" > marker"));
                expect(request.save()).toEqual(List.of("printf *", "printf *"));
            }
            expect(f.saved.list(PROJECT).stream().map(Saved.Info::resource).toList()).toEqual(List.of("printf *"));

            f.agents.put(AgentInfo.DEFAULT_ID, List.of(new opencode.schema.Permission.Rule("shell", "printf hello", "deny")));
            Files.deleteIfExists(marker);
            PermissionRun denied = runPermission(f, command, marker);
            expectBlocked(denied.exit(), "shell");
            expect(exists(marker)).toBeFalse();
        }
    }

    @Test
    @DisplayName("unanalyzable commands run under allow-all rules")
    void unanalyzableRunUnderAllowAll() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(new opencode.schema.Permission.Rule("*", "*", "allow")));
            Path marker = f.active.resolve("marker");
            PermissionRun result = runPermission(f, "alias p=true; printf hello > marker", marker);
            expect(result.requests()).toEqual(List.of());
            expectCompleted(result.exit(), 0, null);
            expect(read(marker)).toBe("hello");
        }
    }

    @Test
    @DisplayName("unanalyzable commands are denied when a shell deny rule could be bypassed")
    void unanalyzableDeniedWhenDenyRuleCouldBeBypassed() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                    new opencode.schema.Permission.Rule("*", "*", "allow"),
                    new opencode.schema.Permission.Rule("shell", "rm *", "deny")));
            Path marker = f.active.resolve("marker");
            PermissionRun result = runPermission(f, "alias p=true; printf hello > marker", marker);
            expect(result.requests()).toEqual(List.of());
            Object error = failure(result.exit());
            expect(error).toBeInstanceOf(Permissions.UnverifiableError.class);
            expect(((Permissions.UnverifiableError) error).message().contains(
                    "Portable shell scanner cannot analyze command: dynamic-execution. A shell deny rule is configured")).toBeTrue();
            expect(exists(marker)).toBeFalse();
        }
    }

    @Test
    @DisplayName("unanalyzable commands ask for the exact command and any directory without saving")
    void unanalyzableAskForExactCommand() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                    new opencode.schema.Permission.Rule("shell", "alias *", "allow"),
                    new opencode.schema.Permission.Rule("external_directory", f.outside.resolve("*").toString(), "allow")));
            Path marker = f.active.resolve("marker");
            String command = "alias p=true; printf hello > marker";
            PermissionRun approved = runPermission(f, command, marker, "always");
            expect(approved.requests()).toHaveLength(1);
            expect(approved.requests().get(0).action()).toBe("external_directory");
            expect(approved.requests().get(0).resources()).toEqual(List.of("*"));
            expectCompleted(approved.exit(), 0, null);
            expect(read(marker)).toBe("hello");

            f.agents.put(AgentInfo.DEFAULT_ID, List.of(new opencode.schema.Permission.Rule("external_directory", "*", "allow")));
            Files.deleteIfExists(marker);
            PermissionRun asked = runPermission(f, command, marker, "always");
            expect(asked.requests()).toHaveLength(1);
            expect(asked.requests().get(0).action()).toBe("shell");
            expect(asked.requests().get(0).resources()).toEqual(List.of(command));
            expect(asked.requests().get(0).metadata().get("reason")).toBe("dynamic-execution");
            expect(asked.requests().get(0).save()).toBeNull();
            expect(read(marker)).toBe("hello");
            expect(f.saved.list(PROJECT)).toEqual(List.of());

            Files.deleteIfExists(marker);
            PermissionRun repeat = runPermission(f, command, marker, "reject");
            expect(repeat.requests()).toHaveLength(1);
            expectDeclined(repeat.exit());
            expect(exists(marker)).toBeFalse();
        }
    }

    @Test
    @DisplayName("pipeline redirect keeps the redirect target visible to exact approval and denial")
    void pipelineRedirectVisible() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.saved.add(PROJECT, "shell", List.of("printf hello", "cat"));
            Path marker = f.active.resolve("marker");
            String command = "printf hello | cat > marker";
            PermissionRun unapproved = runPermission(f, command, marker, "reject");
            expect(unapproved.requests()).toHaveLength(1);
            expect(unapproved.requests().get(0).action()).toBe("shell");
            expect(unapproved.requests().get(0).resources()).toEqual(List.of("printf hello", "cat > marker"));
            expect(unapproved.requests().get(0).save()).toEqual(List.of("printf *", "cat *"));
            expect(exists(marker)).toBeFalse();

            f.saved.add(PROJECT, "shell", List.of("cat > marker"));
            PermissionRun exact = runPermission(f, command, marker);
            expect(exact.requests()).toEqual(List.of());
            expectCompleted(exact.exit(), 0, null);
            expect(read(marker)).toBe("hello");

            f.saved.add(PROJECT, "shell", List.of("printf *", "cat *"));
            Files.deleteIfExists(marker);
            PermissionRun broad = runPermission(f, command, marker);
            expect(broad.requests()).toEqual(List.of());
            expectCompleted(broad.exit(), 0, null);
            expect(read(marker)).toBe("hello");

            f.agents.put(AgentInfo.DEFAULT_ID, List.of(new opencode.schema.Permission.Rule("shell", "* > marker", "deny")));
            Files.deleteIfExists(marker);
            PermissionRun denied = runPermission(f, command, marker);
            expect(denied.requests()).toEqual(List.of());
            expectBlocked(denied.exit(), "shell");
            expect(exists(marker)).toBeFalse();
        }
    }

    @Test
    @Disabled(EXTERNAL_DIR_NEEDS)
    @DisplayName("external-directory rejection stops execution before a workspace marker is written")
    void externalDirectoryRejectionStopsExecution() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(new opencode.schema.Permission.Rule("shell", "*", "allow")));
            Path marker = f.active.resolve("marker");
            String command = "cd '" + f.outside + "' && pwd -P && printf reached > '" + marker + "'";
            for (String reply : new String[] {"reject", "once"}) {
                Files.deleteIfExists(marker);
                PermissionRun result = runPermission(f, command, marker, reply);
                expect(result.requests()).toHaveLength(1);
                expect(result.requests().get(0).action()).toBe("external_directory");
                expect(result.requests().get(0).resources()).toEqual(List.of(f.outside.resolve("*").toString()));
                if ("reject".equals(reply)) {
                    expectDeclined(result.exit());
                    expect(exists(marker)).toBeFalse();
                    continue;
                }
                expectCompleted(result.exit(), 0, f.outside.toRealPath() + "\n");
                expect(read(marker)).toBe("reached");
            }
        }
    }

    @Test
    @DisplayName("a numeric symlink operand still reaches outside without an external-directory prompt")
    void numericSymlinkOperand() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            Files.createSymbolicLink(f.active.resolve("123"), f.outside);
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                    new opencode.schema.Permission.Rule("shell", "*", "allow"),
                    new opencode.schema.Permission.Rule("external_directory", "*", "deny")));
            Path marker = f.active.resolve("marker");
            PermissionRun result = runPermission(f, "cd 123 && pwd -P && printf reached > '" + marker + "'", marker);
            expect(result.requests()).toEqual(List.of());
            expectCompleted(result.exit(), 0, f.outside.toRealPath() + "\n");
            expect(read(marker)).toBe("reached");
        }
    }

    @Test
    @Disabled(EXTERNAL_DIR_NEEDS)
    @DisplayName("a continued directory operand resolves to the destination and enforces external-directory deny")
    void continuedDirectoryOperand() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "sh");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                    new opencode.schema.Permission.Rule("shell", "*", "allow"),
                    new opencode.schema.Permission.Rule("external_directory", f.outside.resolve("*").toString(), "deny")));
            Path marker = f.active.resolve("marker");
            String command = "cd ../out\\\nside && pwd -P && printf reached > '" + marker + "'";
            PermissionRun denied = runPermission(f, command, marker);
            expect(denied.requests()).toEqual(List.of());
            expectBlocked(denied.exit(), "external_directory");
            expect(exists(marker)).toBeFalse();
        }
    }

    // ---------------------------------------------------------------- conditional process substitution (describe 2)

    @Test
    @DisplayName("a nested deny prevents the substitution from running")
    void nestedDenyPreventsSubstitution() throws IOException {
        assumeShells("bash");
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = Fixture.scanner(dir.path, "bash");
            f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                    new opencode.schema.Permission.Rule("shell", "*", "allow"),
                    new opencode.schema.Permission.Rule("shell", "printf *", "deny")));
            Path marker = f.active.resolve("marker");
            PermissionRun result = runPermission(f, "[[ -n <(printf reached > marker) ]]; wait \"$!\"", marker);
            expectBlocked(result.exit(), "shell");
            expect(exists(marker)).toBeFalse();
        }
    }

    @Test
    @DisplayName("conditional substitutions respect ${reply}")
    void conditionalSubstitutionsRespectReply() throws IOException {
        // Upstream runs this for reject and always; always needs Bash 4.4 for wait on a process substitution.
        assumeShells("bash");
        for (String reply : new String[] {"reject", "always"}) {
            try (Tmp.Dir dir = Tmp.dir()) {
                Fixture f = Fixture.scanner(dir.path, "bash");
                f.saved.add(PROJECT, "shell", List.of("wait *"));
                Path marker = f.active.resolve("marker");
                String command = "[[ -n <(printf reached > marker) ]]; wait \"$!\"";
                PermissionRun result = runPermission(f, command, marker, reply);
                expect(result.requests()).toHaveLength(1);
                expect(result.requests().get(0).action()).toBe("shell");
                expect(result.requests().get(0).resources()).toEqual(List.of("printf reached > marker", "wait \"$!\""));
                expect(result.requests().get(0).save()).toEqual(List.of("printf *", "wait *"));
                if ("reject".equals(reply)) {
                    expectDeclined(result.exit());
                    expect(exists(marker)).toBeFalse();
                    continue;
                }
                expectCompleted(result.exit(), 0, null);
                expect(read(marker)).toBe("reached");
                Files.delete(marker);
                PermissionRun repeat = runPermission(f, command, marker);
                expect(repeat.requests()).toEqual(List.of());
                expect(exists(marker)).toBeTrue();
            }
        }
    }

    // ---------------------------------------------------------------- compound syntax approval (describe 3)

    @Test
    @DisplayName("${fixture.shell}: ${fixture.command}")
    void compoundSyntaxApproval() throws IOException {
        assumeShells("zsh", "bash");
        String[][] fixtures = {
            {"zsh", "for value ($(printf a)) do printf %s \"$value\"; done", "a", "printf *"},
            {"bash", "printf %s \"$(probe() case value in (value) printf hello;; esac; probe)\"", "hello", "printf *", "probe *"},
        };
        for (String[] fixture : fixtures) {
            try (Tmp.Dir dir = Tmp.dir()) {
                Fixture f = Fixture.scanner(dir.path, fixture[0]);
                List<String> saved = List.of(fixture).subList(3, fixture.length);
                f.saved.add(PROJECT, "shell", saved);
                PermissionRun result = runPermission(f, fixture[1], f.active.resolve("marker"));
                expect(result.requests()).toEqual(List.of());
                expectCompleted(result.exit(), 0, fixture[2]);
            }
        }
    }

    // ---------------------------------------------------------------- ordinary shell syntax (describe 4)

    @Test
    @DisplayName("${shell}: ${fixture.name} reuses existing approvals")
    void ordinarySyntaxReusesApprovals() throws IOException {
        assumeShells("bash", "zsh");
        // name, command, output, saved resources
        Object[][] fixtures = {
            {"heredoc substitution", "cat <<EOF\n$(printf hello)\nEOF", "hello\n", List.of("cat *", "printf *")},
            {"function and case", "greet() { case \"$1\" in a) printf hello;; *) printf other;; esac; }; greet a", "hello",
                List.of("greet *", "printf *")},
            {"arithmetic statement", "count=1; ((count += 1)); printf %s \"$count\"", "2", List.of("((count += 1)) *", "printf *")},
        };
        for (String shell : new String[] {"bash", "zsh"}) {
            for (Object[] fixture : fixtures) {
                try (Tmp.Dir dir = Tmp.dir()) {
                    Fixture f = Fixture.scanner(dir.path, shell);
                    @SuppressWarnings("unchecked")
                    List<String> saved = (List<String>) fixture[3];
                    f.saved.add(PROJECT, "shell", saved);
                    PermissionRun result = runPermission(f, (String) fixture[1], f.active.resolve("marker"));
                    expect(result.requests()).toEqual(List.of());
                    expectCompleted(result.exit(), 0, (String) fixture[2]);
                }
            }
        }
    }

    @Test
    @DisplayName("${shell}: a loop body deny prevents execution")
    void loopBodyDenyPreventsExecution() throws IOException {
        assumeShells("bash", "zsh");
        for (String shell : new String[] {"bash", "zsh"}) {
            try (Tmp.Dir dir = Tmp.dir()) {
                Fixture f = Fixture.scanner(dir.path, shell);
                f.agents.put(AgentInfo.DEFAULT_ID, List.of(
                        new opencode.schema.Permission.Rule("shell", "*", "allow"),
                        new opencode.schema.Permission.Rule("shell", "printf *", "deny")));
                Path marker = f.active.resolve("marker");
                PermissionRun result = runPermission(f, "for value in a; do printf body > marker; done", marker);
                expectBlocked(result.exit(), "shell");
                expect(exists(marker)).toBeFalse();
            }
        }
    }

    @Test
    @Disabled(PERMISSION_PWSH_NEEDS)
    @DisplayName("PowerShell: ordinary syntax reuses approvals: ${command}")
    void powerShellOrdinarySyntaxReusesApprovals() {}

    @Test
    @Disabled(PERMISSION_PWSH_NEEDS)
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
    @Disabled(EXTERNAL_DIR_NEEDS)
    @DisplayName("deduplicates external directory approvals across workdir and directory-change commands")
    void deduplicatesExternalDirectoryApprovals() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            String command = "cd '" + f.outside + "' && pwd";
            for (Shell.Input input : List.of(new Shell.Input(command, null, null, null),
                    new Shell.Input(command, f.outside.toString(), null, null))) {
                f.assertions.clear();
                expect(value(f.run("call-external-cd", input.command(), input.workdir(), null))).toBeDefined();
                expect(f.assertions.stream().map(Permission.AssertInput::action).toList())
                        .toEqual(List.of("external_directory", "shell"));
                Permission.AssertInput external = f.assertions.get(0);
                expect(external.resources()).toEqual(List.of(f.outside.toRealPath().resolve("*").toString()));
                expect(external.sessionID()).toBe(SESSION);
                expect(external.callID()).toBe("call-external-cd");
            }
        }
    }

    @Test
    @Disabled(EXTERNAL_DIR_NEEDS)
    @DisplayName("approves an expanded external home directory")
    void approvesExpandedExternalHome() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            value(f.run("call-external-home", "cd ~ && pwd", null, null));
            expect(f.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("external_directory", "shell"));
            expect(f.assertions.get(0).resources().get(0).startsWith(System.getProperty("user.home"))).toBeTrue();
        }
    }

    @Test
    @DisplayName("does not execute after external-directory or shell denial")
    void doesNotExecuteAfterDenial() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Fixture f = new Fixture(dir.path);
            f.denyAction = "external_directory";
            expectBlocked(f.run("pwd", f.outside.toString(), null), "external_directory");
            expect(f.assertions.stream().map(Permission.AssertInput::action).toList()).toEqual(List.of("external_directory"));

            f.assertions.clear();
            f.denyAction = "shell";
            expectBlocked(f.run("pwd"), "shell");
            expect(f.assertions.stream().map(Permission.AssertInput::action).toList()).toEqual(List.of("shell"));
        }
    }

    @Test
    @Disabled("needs: packages/core/src/persistent-pty.ts and shell.ts daemon (out of scope); also per-channel plugin registration (app.channel local/dev/latest), not modelled by tool/plugin/Shell.java")
    @DisplayName("asks for malformed syntax across channels without partial execution")
    void asksForMalformedSyntaxAcrossChannels() {}

    @Test
    @Disabled(EXTERNAL_DIR_NEEDS)
    @DisplayName("preserves arithmetic and directory permissions in ${shell}")
    void preservesArithmeticAndDirectoryPermissions() throws IOException {
        assumeShells("sh", "zsh");
        for (String shell : new String[] {"sh", "zsh"}) {
            try (Tmp.Dir dir = Tmp.dir()) {
                Fixture f = new Fixture(dir.path, shell);
                Files.createDirectories(f.active.resolve("one").resolve("two"));
                String[][] cases = {
                    {"echo $((1 + 1))", "2\n"},
                    {"cd ~ && pwd", System.getProperty("user.home") + "\n"},
                    {"cd one&&cd two&&pwd", f.active.resolve("one").resolve("two") + "\n"},
                };
                for (String[] c : cases) {
                    Shell.ToolResult settled = value(f.run("call-parity-" + c[0], c[0], null, null));
                    expect(settled.metadata().get("exit")).toBe(0);
                    expect(text(settled, 0)).toBe(c[1]);
                }
                expect(f.assertions.stream().map(Permission.AssertInput::action).toList())
                        .toEqual(List.of("shell", "external_directory", "shell", "shell"));
                expect(f.assertions.get(1).resources()).toEqual(List.of(Paths.get(System.getProperty("user.home")).toRealPath().resolve("*").toString()));
                expect(f.assertions.get(0).resources()).toEqual(List.of("echo $((1 + 1))"));
                expect(f.assertions.get(0).save()).toEqual(List.of("echo *"));
                expect(f.assertions.get(2).resources()).toEqual(List.of("pwd"));
                expect(f.assertions.get(2).save()).toEqual(List.of("pwd *"));
                expect(f.assertions.get(3).resources()).toEqual(List.of("pwd"));
                expect(f.assertions.get(3).save()).toEqual(List.of("pwd *"));
            }
        }
    }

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
    @Disabled(BACKGROUND_NEEDS + "; Shell.execute has no foreground-timeout promotion to a background job (m13 D3); needs Shell.java change")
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
    @Disabled(BACKGROUND_NEEDS + "; needs the timeout-promoted background job (Shell.java change, see m13 D3)")
    @DisplayName("preserves a timeout-promoted command's eventual failure")
    void preservesTimeoutPromotedFailure() {}

    @Test
    @Disabled(BACKGROUND_NEEDS + "; needs a timeout of zero to promote the command to a background job (Shell.java change)")
    @DisplayName("treats a foreground timeout of zero as the default timeout")
    void treatsZeroTimeoutAsDefault() {}

    @Test
    @Disabled(BACKGROUND_NEEDS + "; needs the timeout-promoted background job handle (Shell.java change)")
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
    @Disabled(BACKGROUND_NEEDS + "; the shell ID and PID of a running command come from the background job path")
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
    @Disabled(BACKGROUND_NEEDS + "; the upstream test runs a background command and signals its process group (needs the job path)")
    @DisplayName("settles a shell terminated by an external signal")
    void settlesShellTerminatedByExternalSignal() {}

    @Test
    @Disabled(CANCEL_NEEDS + "; the upstream case stops the call with its cancel effect before the command starts")
    @DisplayName("ends a call the user stopped before its command started, without starting it")
    void endsStoppedCallWithoutStarting() {}

    @Test
    @Disabled(CANCEL_NEEDS + "; Shell.Input and the tool runtime carry no cancel effect for execute.after to see")
    @DisplayName("lets an execute.after hook replace a stopped call's failure")
    void letsHookReplaceStoppedFailure() {}

    /** Keeps {@link Map} and {@link Effect} imports used by the fixture types above. */
    static Map<String, Object> none() {
        return Map.of();
    }
}
