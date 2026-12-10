package opencode.core.shell;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import opencode.core.session.BackgroundResult;
import opencode.schema.Shell;

/** Port of shell/result.ts ({@code export * as ShellResult}). */
public final class Result {
    private Result() {}

    /** Upstream {@code Result}: the shell info and the captured output (null when the capture is gone). */
    public record ShellResult(Shell.Info info, Capture capture) {}

    /** {@code capture}: killed says why a command was killed when no exit code or signal tells, e.g. daemon stopped. */
    public record Capture(String output, boolean truncated, String killed) {}

    /** Upstream private {@code Output}: exit/signal/timeout/killed are null when absent. */
    public record Output(String output, boolean truncated, Number exit, String signal, Boolean timeout, String killed) {}

    /** Result of {@link #interrupted}: output, notice and message (output + notice). */
    public record Interrupted(String output, String notice, String message) {}

    /** Input of {@link #notification}. */
    public record NotificationInput(
            String shellID, String jobID, String command, String state, String text, Output output) {}

    /** Result of {@link #notification} / {@link #userNotification}. */
    public record Notification(String text, Map<String, Object> metadata) {}

    /** What the model reads for a command that printed nothing; the output itself stays empty. */
    public static String noOutput(Number exit) {
        return exit != null && exit.doubleValue() == 0 ? "(no output, exit code 0)" : "(no output)";
    }

    private static final String missing = "Shell command output is no longer available.";

    public static final Shell.Output unavailable = new Shell.Output(
            missing,
            missing.getBytes(StandardCharsets.UTF_8).length,
            missing.getBytes(StandardCharsets.UTF_8).length,
            false);

    public static Output output(ShellResult result) {
        Capture c = result.capture();
        return new Output(
                c != null ? c.output() : unavailable.output(),
                c != null && c.truncated(),
                result.info().exit(),
                result.info().signal(),
                "timeout".equals(result.info().status()) ? Boolean.TRUE : null,
                c != null ? c.killed() : null);
    }

    // What the model gets for a command stopped because the user interrupted its call: the output so far, where the
    // full output is, and the shell ID, even when the output fits.
    public static Interrupted interrupted(ShellResult result) {
        Capture capture = result.capture();
        String stopping = "running".equals(result.info().status()) ? "; it is still being stopped" : "";
        String stopped = "Command interrupted by the user (shell ID: " + result.info().id() + ")" + stopping + ".";
        String output;
        String notice;
        if (capture == null) {
            output = unavailable.output();
            notice = stopped;
        } else if (capture.truncated()) {
            output = capture.output();
            notice = stopped;
        } else if (capture.output().isEmpty()) {
            output = "";
            notice = "[no output; output file: " + result.info().file() + "]\n\n" + stopped;
        } else {
            output = capture.output().endsWith("\n")
                    ? capture.output().substring(0, capture.output().length() - 1)
                    : capture.output();
            notice = "[full output saved to " + result.info().file() + "]\n\n" + stopped;
        }
        String message = !output.isEmpty() ? output + "\n\n" + notice : notice;
        return new Interrupted(output, notice, message);
    }

    /** Upstream {@code notice(output, timeout?)}; null when there is no notice. {@code timeout} is in milliseconds. */
    public static String notice(Output output, Number timeout) {
        if (output.killed() != null) return output.killed();
        if (Boolean.TRUE.equals(output.timeout())) {
            String after = timeout != null && timeout.doubleValue() != 0
                    ? " after " + formatSeconds(timeout.doubleValue() / 1000) + " seconds"
                    : "";
            return "Command timed out" + after
                    + ". If it needs longer and isn't waiting for input, rerun with a larger timeout.\nExit code: "
                    + exitCode(output);
        }
        if (output.signal() != null || (output.exit() != null && output.exit().doubleValue() != 0)) {
            return "Exit code: " + exitCode(output);
        }
        return null;
    }

    public static String notice(Output output) {
        return notice(output, null);
    }

    /** JS number-to-string for the seconds value (integers print without a fraction). */
    private static String formatSeconds(double seconds) {
        return seconds == Math.rint(seconds) ? String.valueOf((long) seconds) : String.valueOf(seconds);
    }

    private static final Map<String, Integer> SIGNALS = signals();

    private static Map<String, Integer> signals() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("SIGHUP", 1); m.put("SIGINT", 2); m.put("SIGQUIT", 3); m.put("SIGILL", 4); m.put("SIGTRAP", 5);
        m.put("SIGABRT", 6); m.put("SIGBUS", 7); m.put("SIGFPE", 8); m.put("SIGKILL", 9); m.put("SIGUSR1", 10);
        m.put("SIGSEGV", 11); m.put("SIGUSR2", 12); m.put("SIGPIPE", 13); m.put("SIGALRM", 14); m.put("SIGTERM", 15);
        m.put("SIGCHLD", 17); m.put("SIGCONT", 18); m.put("SIGSTOP", 19); m.put("SIGTSTP", 20); m.put("SIGTTIN", 21);
        m.put("SIGTTOU", 22); m.put("SIGURG", 23); m.put("SIGXCPU", 24); m.put("SIGXFSZ", 25); m.put("SIGVTALRM", 26);
        m.put("SIGPROF", 27); m.put("SIGWINCH", 28); m.put("SIGIO", 29); m.put("SIGPWR", 30); m.put("SIGSYS", 31);
        return m;
    }

    // A signal reads as the shell's 128 + signal number convention, followed by its name.
    private static String exitCode(Output output) {
        if (output.exit() != null) return formatNumber(output.exit());
        Integer signal = output.signal() == null ? null : SIGNALS.get(output.signal());
        return signal == null ? "unknown" : (128 + signal) + " (" + output.signal() + ")";
    }

    private static String formatNumber(Number n) {
        double d = n.doubleValue();
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    public static Map<String, Object> metadata(Output output) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("truncated", output.truncated());
        if (output.exit() != null) m.put("exit", output.exit());
        if (output.signal() != null) m.put("signal", output.signal());
        if (output.timeout() != null) m.put("timeout", output.timeout());
        if (output.killed() != null) m.put("killed", true);
        return m;
    }

    public static Notification notification(NotificationInput input) {
        String text = BackgroundResult.render(
                "kind=\"shell\" id=\"" + (input.jobID() != null ? input.jobID() : input.shellID())
                        + "\" state=\"" + input.state() + "\" command=\"" + input.command() + "\"",
                input.text());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", "shell");
        m.put("shellID", input.shellID());
        if (input.jobID() != null) m.put("jobID", input.jobID());
        m.put("state", input.state());
        if (input.output() != null) m.putAll(metadata(input.output()));
        return new Notification(text, m);
    }

    /** Upstream {@code userNotification}: the message for a command the user ran in the shell. */
    public static Notification userNotification(ShellResult result) {
        Output captured = output(result);
        boolean killed = "killed".equals(result.info().status());
        String status;
        if (killed) status = "Cancelled";
        else if (captured.exit() != null && captured.exit().doubleValue() == 0) status = null;
        else status = Objects.requireNonNullElse(notice(captured), "Exit code: unknown");
        String body = (!captured.output().isEmpty() ? captured.output() : noOutput(captured.exit()));
        List<String> parts = new java.util.ArrayList<>();
        parts.add(body);
        if (status != null && !status.isEmpty()) parts.add(status);
        Notification message = notification(new NotificationInput(
                result.info().id(),
                null,
                result.info().command(),
                killed ? "cancelled" : "completed",
                String.join("\n\n", parts),
                captured));
        return new Notification("The following shell command was executed by the user:\n" + message.text(), message.metadata());
    }
}
