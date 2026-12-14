package opencode.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolFailure;

/** Reduced port of the bash tool: runs a command in root with a timeout. */
public final class ShellTool {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_CHARS = 30000;
    /** Shell children that are running now, so a cancelled turn can kill them from another thread. */
    private static final Set<Process> RUNNING = ConcurrentHashMap.newKeySet();

    private ShellTool() {}

    public static Tool tool(Path root) {
        ObjectNode s = JSON.createObjectNode().put("type", "object");
        ObjectNode p = s.putObject("properties");
        p.putObject("command").put("type", "string");
        p.putObject("timeoutSeconds").put("type", "number");
        s.putArray("required").add("command");
        return ToolSupport.of(
                "bash",
                "Run a shell command in the project root. Output is capped to the last " + MAX_CHARS + " characters.",
                s,
                (in, ctx) -> Effect.suspend(() -> {
                    String cmd = in.path("command").asText("");
                    if (cmd.isBlank()) return Effect.fail(new ToolFailure("command is required"));
                    long timeout = in.path("timeoutSeconds").asLong(120);
                    boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
                    List<String> argv = win ? List.of("cmd", "/c", cmd) : List.of("bash", "-lc", cmd);
                    Process proc;
                    try {
                        proc = new ProcessBuilder(argv)
                                .directory(root.toFile())
                                .redirectErrorStream(true)
                                .redirectInput(ProcessBuilder.Redirect.from(
                                        new java.io.File(win ? "NUL" : "/dev/null")))
                                .start();
                    } catch (Exception e) {
                        return Effect.fail(new ToolFailure("Failed to start command: " + e.getMessage()));
                    }
                    RUNNING.add(proc);
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    Thread reader = Thread.ofVirtual().start(() -> {
                        try (var is = proc.getInputStream()) {
                            byte[] b = new byte[8192];
                            int n;
                            while ((n = is.read(b)) > 0) {
                                synchronized (buf) {
                                    buf.write(b, 0, n);
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    });
                    boolean done;
                    try {
                        done = proc.waitFor(timeout, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        killTree(proc);
                        RUNNING.remove(proc);
                        Thread.currentThread().interrupt();
                        return Effect.fail(new ToolFailure("Interrupted"));
                    }
                    RUNNING.remove(proc);
                    if (!done) killTree(proc);
                    try {
                        reader.join(2000);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    String out;
                    synchronized (buf) {
                        out = buf.toString(StandardCharsets.UTF_8);
                    }
                    if (out.length() > MAX_CHARS)
                        out = "(output truncated, showing last " + MAX_CHARS + " characters)\n"
                                + out.substring(out.length() - MAX_CHARS);
                    if (!done) return Effect.succeed(out + "\n(command timed out after " + timeout + " seconds)");
                    int code = proc.exitValue();
                    if (code != 0) out = out + (out.isEmpty() || out.endsWith("\n") ? "" : "\n") + "exit code " + code;
                    return Effect.succeed(out);
                }));
    }

    /** Kills every shell command that is still running, along with its children. */
    public static void killRunning() {
        for (Process p : RUNNING) killTree(p);
    }

    private static void killTree(Process p) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        try {
            p.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
