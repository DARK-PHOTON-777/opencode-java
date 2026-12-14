package opencode.core.tool.plugin;

import effect4j.Effect;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Permission;
import opencode.core.Shell.Create;
import opencode.core.Shell.NotFound;
import opencode.core.permission.Policy;
import opencode.core.plugin.Context;
import opencode.core.shell.Permissions;
import opencode.core.shell.Result;
import opencode.schema.Shell.Info;

/**
 * Port of core/src/tool/plugin/shell.ts (namespace {@code ShellTool}): the model-facing shell command tool, for a
 * command run on this machine in the foreground.
 *
 * <p>Not ported (see port/status/m13-shell.md): background jobs and the notification they send, the daemon and remote
 * environments, Code Mode and automations, the user-stop (cancel) path, the durable call phases, the timeout hand-off
 * to the background, and the plugin hooks around {@code shell.create}. A foreground timeout stops the command and
 * fails the call, as upstream does for an automation's command; upstream moves a direct call's command to the
 * background instead.
 *
 * <p>Output schemas and descriptions are upstream text. Upstream's Effect {@code Schema} is not generated here, so
 * {@link #INPUT_SCHEMA} and {@link #OUTPUT_SCHEMA} are maps.
 */
public final class Shell {
    private Shell() {}

    /** Upstream {@code name}. */
    public static final String NAME = "shell";
    /** Upstream {@code DEFAULT_TIMEOUT_MS}: 2 minutes. */
    public static final long DEFAULT_TIMEOUT_MS = 2 * 60 * 1_000L;

    /** Upstream {@code BACKGROUND_INSTRUCTION}. */
    public static final String BACKGROUND_INSTRUCTION = "You will be notified automatically when the command finishes. "
            + "The notification will include the command's output. Unless the user explicitly asks otherwise, DO NOT poll "
            + "for completion, even if you need the final result to continue. Repeatedly sleeping and reading or searching "
            + "the output file is polling, not useful work. You may read the current output if it lets you do useful work "
            + "now, but do not repeatedly check it while waiting for the command to finish. Keep working on anything that "
            + "does not depend on the result. If you have nothing else to do, end your response; you will be resumed "
            + "automatically when the command finishes.";

    /** Upstream {@code OS}: the platform name the description uses. */
    public static String os() {
        String p = System.getProperty("os.name", "").toLowerCase();
        if (p.startsWith("mac")) return "macOS";
        if (p.startsWith("windows")) return "Windows";
        if (p.startsWith("linux")) return "Linux";
        return p;
    }

    /** Upstream {@code description(shell?, codeMode)}. */
    public static String description(String shell, boolean codeMode) {
        List<String> parts = new ArrayList<>();
        parts.add("Execute a shell command and return its output.");
        if (shell != null && !shell.isEmpty()) parts.add("Commands run on " + os() + " using " + shell + ".");
        parts.add("Quote file paths containing spaces or special characters.");
        parts.add("Prefer dedicated tools over shell commands when possible.");
        parts.add("When output is large, the full result is saved to a file and a truncated preview is returned.");
        parts.add("Rely on automatic truncation unless filtering the output is more useful.");
        // Code Mode has no timeout or background parameter.
        if (codeMode) {
            parts.add("Commands run until they exit.");
        } else {
            parts.add("Commands still running after their timeout move to the background.");
            parts.add("Background commands return immediately, and you will be notified when they complete.");
        }
        parts.add("The current session ID is available in the OPENCODE_SESSION_ID environment variable.");
        return String.join(" ", parts);
    }

    /** Upstream {@code Input} as a JSON Schema (the descriptions are verbatim). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "command", Map.of("type", "string", "description", "Shell command string to execute"),
                    "workdir", Map.of("type", "string", "description",
                            "Working directory to execute the command in. Defaults to the current working directory. "
                                    + "When possible, avoid changing directories in the command and set the working "
                                    + "directory here instead."),
                    "timeout", Map.of("type", "integer", "minimum", 0, "description",
                            "Optional timeout in milliseconds (default " + DEFAULT_TIMEOUT_MS + "). When it expires, a "
                                    + "foreground command moves to the background and a background command is stopped."),
                    "background", Map.of("type", "boolean", "description",
                            "Run the command in the background and return immediately (useful for dev servers and "
                                    + "long-running builds). You do not need to use '&' at the end of the command when "
                                    + "using this parameter. You will be notified when it completes. DO NOT poll for "
                                    + "completion.")),
            "required", List.of("command"),
            "additionalProperties", false);

    /** Upstream {@code StructuredOutput} as a JSON Schema (descriptions verbatim). */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "shellID", Map.of("type", "string", "description",
                            "Present only while the command is still running in the background. You will be notified "
                                    + "when it exits. A result without shellID is final."),
                    "exitCode", Map.of("type", List.of("number", "null"), "description",
                            "The exit code once the command has exited: 0 means success. null while it is still "
                                    + "running, or when a signal ended it."),
                    "signal", Map.of("type", "string", "description", "The signal that ended the command, if any"),
                    "killed", Map.of("type", "string", "description",
                            "Why the command ended without an exit code, when the reason is known: the machine's worker "
                                    + "restarted or lost the process, or the local process daemon stopped"),
                    "fullOutputPath", Map.of("type", "string", "description",
                            "File with the full output, when output was truncated or the command is running in the background"),
                    "pid", Map.of("type", "integer", "minimum", 0, "description",
                            "Process ID while the command is running in the background"),
                    "wallTimeSeconds", Map.of("type", "number", "description", "Seconds since the command started"),
                    "output", Map.of("type", "string", "description",
                            "Combined stdout and stderr as one string; there are no separate stdout or stderr fields. "
                                    + "While shellID is present it is a notice instead, and the full output streams to "
                                    + "fullOutputPath.")),
            "required", List.of("exitCode", "wallTimeSeconds", "output"),
            "additionalProperties", false);

    /** Upstream {@code Input.Type}. {@code timeout} and {@code background} are null when absent. */
    public record Input(String command, String workdir, Long timeout, Boolean background) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            Object timeout = map.get("timeout");
            return new Input((String) map.get("command"), (String) map.get("workdir"),
                    timeout == null ? null : ((Number) timeout).longValue(), (Boolean) map.get("background"));
        }
    }

    /** Upstream {@code Output.Type} (structured): the fields a finished, backgrounded or failed call reports. */
    public record Output(String output, Integer exit, String signal, String killed, Boolean truncated, Boolean timeout,
            String status, double wallTimeSeconds, String fullOutputPath, String shellID, Integer pid) {}

    /** The tool result: upstream's {@code { output, content, metadata }}. */
    public record ToolResult(Map<String, Object> output, List<String> content, Map<String, Object> metadata) {}

    /** Upstream {@code wallTimeSeconds(time, end)}. */
    public static double wallTimeSeconds(long started, long end) {
        return Math.max(0, end - started) / 1_000.0;
    }

    /** Upstream {@code resultMessages(output, timeout?)}: the output text and the notice, when there is one. */
    public static List<String> resultMessages(Output output, Long timeout) {
        String notice = "running".equals(output.status()) ? BACKGROUND_INSTRUCTION : noticeOf(output, timeout);
        List<String> out = new ArrayList<>();
        out.add(output.output() != null && !output.output().isEmpty() ? output.output()
                : Result.noOutput(output.exit()));
        if (notice != null) out.add(notice);
        return out;
    }

    private static String noticeOf(Output output, Long timeout) {
        Result.Output r = new Result.Output(output.output(), Boolean.TRUE.equals(output.truncated()),
                output.exit(), output.signal(), Boolean.TRUE.equals(output.timeout()) ? Boolean.TRUE : null, output.killed());
        return Result.notice(r, timeout);
    }

    /** Upstream {@code toolResult(output, timeout?)}: the structured output, the text content and the metadata. */
    public static ToolResult toolResult(Output output, Long timeout) {
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("output", output.output());
        structured.put("wallTimeSeconds", output.wallTimeSeconds());
        if (output.signal() != null) structured.put("signal", output.signal());
        if (output.killed() != null) structured.put("killed", output.killed());
        if (output.fullOutputPath() != null) structured.put("fullOutputPath", output.fullOutputPath());
        if (output.pid() != null) structured.put("pid", output.pid());
        if (output.shellID() != null) structured.put("shellID", output.shellID());
        structured.put("exitCode", output.exit());
        List<String> content = resultMessages(output, timeout);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("status", output.status());
        metadata.putAll(Result.metadata(new Result.Output(output.output(), Boolean.TRUE.equals(output.truncated()),
                output.exit(), output.signal(), Boolean.TRUE.equals(output.timeout()) ? Boolean.TRUE : null,
                output.killed())));
        if (output.shellID() != null) metadata.put("shellID", output.shellID());
        if (output.pid() != null) metadata.put("pid", output.pid());
        return new ToolResult(structured, content, metadata);
    }

    /** Upstream {@code finished(shell, info)}: waits for the command, then reads what it printed. */
    public static Output finished(opencode.core.Shell shell, Info info) {
        opencode.core.Shell.ShellResult result = shell.result(info, null);
        if (result.capture() == null) throw new NotFound(info.id());
        long completed = result.info().time().completed() != null ? result.info().time().completed().longValue()
                : System.currentTimeMillis();
        Result.Output captured = Result.output(new Result.ShellResult(result.info(), result.capture()));
        return new Output(captured.output(), captured.exit() == null ? null : captured.exit().intValue(), captured.signal(),
                captured.killed(), captured.truncated(), captured.timeout() != null && captured.timeout(), "completed",
                wallTimeSeconds(result.info().time().started().longValue(), completed),
                result.capture().truncated() ? info.file() : null, null, null);
    }

    /** Upstream {@code backgroundText(info, timeout?)}. */
    public static String backgroundText(Info info, Long timeout) {
        List<String> lines = new ArrayList<>();
        lines.add("Command moved to the background (shell ID: " + info.id() + ").");
        if (info.pid() != null) lines.add("PID: " + info.pid());
        lines.add("Output is streaming to: " + info.file());
        if (timeout != null) {
            lines.add("");
            lines.add("The command did not finish within its timeout of " + (timeout / 1_000) + " seconds and was moved to "
                    + "the background. Do not start another copy while it is running.");
        }
        return String.join("\n", lines);
    }

    /** Upstream {@code backgroundToolResult(info)}: the tool result of a call whose command moved to the background. */
    public static ToolResult backgroundToolResult(Info info) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("shellID", info.id());
        metadata.put("status", "running");
        metadata.put("truncated", false);
        if (info.pid() != null) metadata.put("pid", info.pid());
        return new ToolResult(Map.of(), List.of(backgroundText(info, null), BACKGROUND_INSTRUCTION), metadata);
    }

    /** Supplies what the tool needs from its host; upstream reads these from services. */
    public record Dependencies(FileAccess.Service access, Permission.Service permission, FileAccess.Target workingDirectory,
            opencode.core.Shell shell, String shellName, Policy.Value policy, String root, String home,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {}

    /** {@link #validateWorkdir} as an Effect: its message is the failure's message, as upstream reports it. */
    static Effect<Void, Object> validateWorkdirEffect(FileAccess.Target target) {
        try {
            validateWorkdir(target);
            return Effect.succeed(null);
        } catch (IllegalStateException e) {
            return Effect.fail(new opencode.core.tool.Runtime.Failure(e.getMessage(), e));
        }
    }

    /** Validates a working directory before the command starts (upstream {@code validateWorkdir}). */
    static void validateWorkdir(FileAccess.Target target) {
        Path p = Paths.get(target.absolute());
        if (!Files.exists(p)) {
            throw new IllegalStateException("Working directory does not exist: " + target.absolute());
        }
        if (!Files.isDirectory(p)) {
            throw new IllegalStateException("Working directory is not a directory: " + target.absolute());
        }
    }

    /**
     * Upstream {@code execute}, foreground local path: resolves the working directory, asks for the command's
     * permissions, validates the directory, runs the command and reads its result. A timeout fails the call with the
     * output so far, as for an automation's command.
     */
    public static Effect<ToolResult, Object> execute(Dependencies deps, Input input, FileAccess.Invocation context) {
        FileAccess.Target workingDirectory = deps.workingDirectory();
        // A relative workdir is joined to the working directory; the stand-in resolves absolute paths only.
        String cwd = input.workdir() != null
                ? Paths.get(workingDirectory.absolute()).resolve(input.workdir()).normalize().toString()
                : workingDirectory.absolute();
        long timeout = input.timeout() != null && input.timeout() > 0 ? input.timeout() : DEFAULT_TIMEOUT_MS;
        return deps.access().resolve(cwd, "directory").flatMap(target -> {
            FileAccess.Target t = (FileAccess.Target) target;
            Permissions.Input req = new Permissions.Input(input.command(), deps.shellName(), t, false,
                    Effect.succeed(deps.policy()), deps.root(), deps.home());
            return Permissions.requests(deps.access(), req).flatMap(requests -> {
                Effect<Void, Object> asserts = Effect.forEachDiscard(requests, r -> deps.permission().assertPermission(
                        new Permission.AssertInput(context.sessionID(), context.callID(), r.action(), r.resources(),
                                r.save(), r.metadata())));
                return asserts.flatMap(ignoredAsserts -> validateWorkdirEffect(t)
                        .flatMap(ignoredValid -> start(deps, input, t, cwd, timeout)));
            });
        });
    }

    private static Effect<ToolResult, Object> start(Dependencies deps, Input input, FileAccess.Target t, String cwd,
            long timeout) {
        Map<String, String> env = new LinkedHashMap<>(System.getenv());
        env.put("AGENT", "1");
        env.put("OPENCODE", "1");
        env.putIfAbsent("AI_AGENT", "opencode");
        Create create = new Create(input.command(), cwd, timeout, Map.of(), null, false, false);
        Info info;
        Output out;
        try {
            info = deps.shell().create(create, null, deps.workingDirectory().absolute(), env);
            out = finished(deps.shell(), info);
            deps.shell().release(info.id());
        } catch (RuntimeException e) {
            return Effect.fail(new opencode.core.tool.Runtime.Failure("Unable to execute command: " + input.command(), e));
        }
        // A timed-out command fails the call with the output so far (upstream's automation path).
        if (Boolean.TRUE.equals(out.timeout()))
            return Effect.fail(new opencode.core.tool.Runtime.Failure(
                    String.join("\n\n", resultMessages(out, timeout)), null));
        return Effect.succeed(toolResult(out, timeout));
    }

    /**
     * Upstream {@code Plugin}: registers the shell tool with the host. Upstream adds a Code Mode entry only with
     * full_codemode, which this port does not model; the tool is registered with {@code codemode: false}.
     */
    public static Effect<Void, Object> plugin(Context ctx, Dependencies deps) {
        return ctx.tool().transform(editor -> editor.add(tool(deps),
                new Context.Options(Boolean.FALSE, null))).orDie();
    }

    /** The tool as the opencode.ai runtime runs it. */
    public static Tool tool(Dependencies deps) {
        return Tool.tool(NAME, description(deps.shellName(), false), INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(deps, Input.from(input), deps.invocation().apply(context))
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(error instanceof Exception e ? e.getMessage() : String.valueOf(error))),
                null, null);
    }

}
