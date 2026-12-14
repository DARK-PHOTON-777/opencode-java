package opencode.core;

import effect4j.Tagged;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import opencode.core.shell.Capture;
import opencode.core.shell.Result;
import opencode.core.shell.Select;
import opencode.schema.Shell.Info;
import opencode.schema.Shell.Time;

/**
 * Port of core/src/shell.ts ({@code export * as Shell}), restricted to a command run on this machine in the foreground:
 * {@code create}, {@code get}, {@code wait}, {@code result}, {@code stop}, {@code timeout}, {@code remove},
 * {@code release} and {@code list}.
 *
 * <p>Stand-ins and differences (see port/status/m13-shell.md): the Effect service, Location, bus, hooks, persistent
 * process daemon, remote environments, background watching, {@code byToolCall}, {@code handoffPrepared} and
 * {@code output} (paged reads) are not ported. Methods are plain synchronous calls that throw {@link NotFound} where
 * upstream fails with {@code Shell.NotFoundError}. The output directory is a constructor argument (upstream
 * {@code Global.data/shell/<project>}). Process-group kills are approximated by killing the process and its
 * descendants; a signal is reported only when this runner sent it.
 */
public final class Shell {
    /** Upstream {@code DIRECTORY}. */
    public static final String DIRECTORY = "shell";
    /** Upstream {@code STOP_GRACE}: SIGTERM, then SIGKILL after this many milliseconds. */
    public static final long STOP_GRACE_MS = 3_000;
    /** Upstream {@code EXITED_LIMIT}: exited shells kept in memory. */
    public static final int EXITED_LIMIT = 25;
    /** Upstream {@code ToolOutput.MAX_LINES} (core/src/tool-output.ts, not ported). */
    public static final int MAX_LINES = 2_000;
    /** Upstream {@code ToolOutput.MAX_BYTES} (core/src/tool-output.ts, not ported). */
    public static final int MAX_BYTES = 50 * 1024;

    /** Upstream {@code Shell.NotFoundError}. */
    public record NotFoundError(String id) implements Tagged {
        @Override
        public String _tag() {
            return "Shell.NotFoundError";
        }
    }

    /** Thrown by the synchronous API where upstream fails with {@link NotFoundError}. */
    public static final class NotFound extends RuntimeException {
        public final NotFoundError error;

        public NotFound(String id) {
            super("Shell.NotFoundError: " + id);
            this.error = new NotFoundError(id);
        }
    }

    /** Upstream {@code StopReason}. */
    public enum StopReason { timeout, killed }

    /** Upstream {@code CreateInput} plus the runner's own options ({@code shell}, {@code waited}, {@code retain}). */
    public record Create(String command, String cwd, Long timeout, Map<String, Object> metadata, String shell,
            boolean waited, boolean retain) {
        public Create(String command, String cwd, Long timeout, Map<String, Object> metadata) {
            this(command, cwd, timeout, metadata, null, false, false);
        }
    }

    /** The mutable invocation a {@code before} hook edits, upstream {@code ShellCreateBefore}. */
    public static final class Invocation {
        public String command;
        public String cwd;
        public long timeout;
        public String shell;
        public final Map<String, String> env = new HashMap<>();
    }

    /** Upstream {@code Result} of {@code result}: the info and the captured output (null when the output is gone). */
    public record ShellResult(Info info, Result.Capture capture) {}

    private static final class Run {
        final Path output;
        final String shellID;
        volatile Info info;
        Process process;
        Long pid;
        final CompletableFuture<Info> done = new CompletableFuture<>();
        volatile StopReason stopReason;
        volatile Integer killedSignal;
        volatile String writeError;
        Capture.LocalCapture capture;
        Thread pump;
        ScheduledFuture<?> timer;
        boolean retain;
        volatile boolean finished;
        Long completed;
        Integer exit;
        String signal;
        String status = "running";
        final long started;
        final String command;
        final String cwd;
        final String shell;
        final String file;
        final Map<String, Object> metadata;

        Run(String id, Path output, String command, String cwd, String shell, Map<String, Object> metadata, long started) {
            this.output = output;
            this.shellID = id;
            this.command = command;
            this.cwd = cwd;
            this.shell = shell;
            this.file = output.toString();
            this.metadata = metadata;
            this.started = started;
        }
    }

    private final Path outputDir;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "opencode-shell-timer");
        t.setDaemon(true);
        return t;
    });

    /** A runner whose output files live in {@code outputDir} (upstream {@code Global.data/shell/<project>}). */
    public Shell(Path outputDir) {
        this.outputDir = outputDir;
    }

    /** Upstream {@code Shell.ID.ascending()}: {@code sh_} followed by a 12-hex-digit id and a suffix. */
    static String newID() {
        return opencode.schema.Shell.ID_ascending();
    }

    /**
     * Upstream {@code create(input, before)}: runs the command through its shell in the working directory, capturing
     * combined stdout and stderr to a file. {@code before} may edit the invocation (command, cwd, timeout, shell, env)
     * and fails the call by throwing, which leaves nothing running.
     */
    public synchronized Info create(Create input, java.util.function.Consumer<Invocation> before, String baseCwd,
            Map<String, String> baseEnv) {
        Invocation invocation = new Invocation();
        invocation.command = input.command();
        invocation.cwd = input.cwd() != null ? input.cwd() : baseCwd;
        invocation.timeout = input.timeout() != null ? input.timeout() : 0L;
        invocation.shell = input.shell() != null ? input.shell()
                : Select.resolve(new Select.ResolveInput("config"));
        invocation.env.putAll(baseEnv);
        invocation.env.put("TERM", "xterm-256color");
        invocation.env.put("OPENCODE_TERMINAL", "1");
        if (before != null) before.accept(invocation);
        invocation.cwd = Paths.get(baseCwd).resolve(invocation.cwd).normalize().toString();

        String id = newID();
        List<String> args = Select.args(invocation.shell, invocation.command);
        try {
            Files.createDirectories(outputDir);
        } catch (IOException e) {
            throw new RuntimeException("Unable to create the shell output directory", e);
        }
        Path storage = outputDir.resolve(id + ".out");
        long started = System.currentTimeMillis();
        Run run = new Run(id, storage, invocation.command, invocation.cwd, invocation.shell, input.metadata() != null
                ? input.metadata() : Map.of(), started);
        run.retain = input.retain();

        List<String> argv = new ArrayList<>();
        argv.add(invocation.shell);
        argv.addAll(args.subList(0, args.size()));
        ProcessBuilder builder = new ProcessBuilder(argv).directory(Paths.get(invocation.cwd).toFile())
                .redirectErrorStream(true);
        builder.environment().clear();
        builder.environment().putAll(invocation.env);
        try {
            run.process = builder.start();
        } catch (IOException e) {
            throw new RuntimeException("Unable to execute command: " + invocation.command, e);
        }
        run.pid = run.process.pid();
        run.capture = new Capture.LocalCapture(storage);
        run.info = new Info(id, "running", run.command, run.cwd, run.shell, run.file, run.pid, null, null,
                run.metadata, new Time(started, null));
        runs.put(id, run);
        run.pump = pump(run);
        if (invocation.timeout > 0) arm(run, invocation.timeout);
        Thread waiter = new Thread(() -> awaitExit(run), "opencode-shell-wait");
        waiter.setDaemon(true);
        waiter.start();
        return run.info;
    }

    private static Thread pump(Run run) {
        Thread t = new Thread(() -> {
            try (InputStream in = run.process.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) run.capture.write(buf, n);
            } catch (IOException e) {
                run.writeError = e.getMessage();
            } finally {
                run.capture.dispose();
            }
        }, "opencode-shell-pump");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private void arm(Run run, long timeoutMs) {
        run.timer = timers.schedule(() -> stopRun(run, StopReason.timeout), timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void awaitExit(Run run) {
        int code;
        try {
            code = run.process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            code = -1;
        }
        // Output is complete once the pump has closed the file; readers never see a partial file.
        try {
            run.pump.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String signal = null;
        Integer exit = code;
        if (run.killedSignal != null && code == 128 + run.killedSignal) {
            signal = run.killedSignal == 9 ? "SIGKILL" : "SIGTERM";
            exit = null;
        }
        finish(run, signal, exit, System.currentTimeMillis());
    }

    private synchronized void finish(Run run, String signal, Integer exit, long completed) {
        if (run.finished) return;
        run.finished = true;
        if (run.timer != null) run.timer.cancel(false);
        String status = run.stopReason != null ? run.stopReason.name() : "exited";
        run.status = status;
        run.exit = exit;
        run.signal = signal;
        run.completed = completed;
        run.info = new Info(run.shellID, status, run.command, run.cwd, run.shell, run.file, run.pid, exit, signal,
                run.metadata, new Time(run.started, completed));
        run.done.complete(run.info);
    }

    /** Upstream {@code stop(id, reason)}: SIGTERM now, SIGKILL after {@link #STOP_GRACE_MS} if still running. */
    public Info stop(String id, StopReason reason) {
        Run run = find(id);
        stopRun(run, reason);
        return run.info;
    }

    private void stopRun(Run run, StopReason reason) {
        if (run.stopReason != null || run.finished || !run.process.isAlive()) return;
        run.stopReason = reason;
        run.info = new Info(run.shellID, "running", run.command, run.cwd, run.shell, run.file, run.pid, null, null,
                run.metadata, new Time(run.started, null));
        run.killedSignal = 15;
        for (ProcessHandle child : run.process.descendants().toList()) child.destroy();
        run.process.destroy();
        timers.schedule(() -> {
            if (!run.finished && run.process.isAlive()) {
                run.killedSignal = 9;
                for (ProcessHandle child : run.process.descendants().toList()) child.destroyForcibly();
                run.process.destroyForcibly();
            }
        }, STOP_GRACE_MS, TimeUnit.MILLISECONDS);
    }

    /** Upstream {@code timeout(id, duration)}: replaces the running command's timeout; zero clears it. */
    public synchronized Info timeout(String id, long duration) {
        Run run = find(id);
        if (run.stopReason != null || run.finished || !run.process.isAlive()) return run.info;
        if (run.timer != null) run.timer.cancel(false);
        run.timer = null;
        if (duration > 0) arm(run, duration);
        return run.info;
    }

    /** Upstream {@code get(id)}: the current info. */
    public Info get(String id) {
        return find(id).info;
    }

    /** Upstream {@code wait(id)}: blocks until the command reaches a terminal status. */
    public Info wait(String id) {
        Run run = find(id);
        return run.done.join();
    }

    /** Upstream {@code list()}: running commands only. */
    public List<Info> list() {
        List<Info> out = new ArrayList<>();
        for (Run r : runs.values()) if ("running".equals(r.info.status())) out.add(r.info);
        return out;
    }

    /** Upstream {@code release(id)}: clears the retained flag (the cap may evict it). */
    public void release(String id) {
        Run run = find(id);
        run.retain = false;
    }

    /** Upstream {@code remove(id)}: stops the command if running, forgets it and deletes its output file. */
    public void remove(String id) {
        Run run = find(id);
        if (!run.finished && run.process.isAlive()) stopRun(run, StopReason.killed);
        runs.remove(id);
        run.capture.removeFile();
        run.done.completeExceptionally(new NotFound(id));
    }

    private Run find(String id) {
        Run run = runs.get(id);
        if (run == null) throw new NotFound(id);
        return run;
    }

    /**
     * Upstream {@code result(started, { wait })}: waits for the command (up to {@code waitMs} when given, else returns
     * the output so far), then reads what it printed with the limits {@link #MAX_LINES} and {@link #MAX_BYTES}.
     */
    public ShellResult result(Info started, Long waitMs) {
        Run run = runs.get(started.id());
        Info info;
        if (run == null) {
            info = new Info(started.id(), "killed", started.command(), started.cwd(), started.shell(), started.file(),
                    started.pid(), started.exit(), started.signal(), started.metadata(),
                    new Time(started.time().started(), System.currentTimeMillis()));
            return new ShellResult(info, null);
        }
        if (waitMs == null) {
            info = run.done.join();
        } else {
            try {
                info = run.done.get(waitMs, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                info = run.info;
            }
        }
        return new ShellResult(info, capture(info, run));
    }

    /** Upstream {@code result}'s capture part: the output text, cut to the limits, and whether it was truncated. */
    private static Result.Capture capture(Info info, Run run) {
        long maxBytes = Math.min(MAX_BYTES, Capture.MAX_RESULT_BYTES);
        long maxLines = MAX_LINES;
        Capture.Store store = run.capture;
        long written = store.size();
        byte[] all = written <= maxBytes + 3 ? store.read(0, written) : null;
        boolean running = "running".equals(info.status());
        long size = written;
        if (running) {
            byte[] ending = all != null ? all : store.read(Math.max(0, written - 4), Math.min(written, 4));
            Split split = splitCharacter(ending, ending.length, true);
            size = written - ending.length + (split != null ? split.start : ending.length);
        }
        byte[] whole = all != null && size <= maxBytes ? java.util.Arrays.copyOf(all, (int) size) : null;
        String error = store.error();
        String stoppedEarly = error != null ? "\n\n[output file " + info.file() + " stopped early: " + error + "]" : "";
        if (whole != null && newlinesIn(whole) + (whole.length == 0 || whole[whole.length - 1] == 10 ? 0 : 1) <= maxLines) {
            String text = new String(whole, StandardCharsets.UTF_8);
            String shown = !stoppedEarly.isEmpty() && text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
            String out = !shown.isEmpty() ? shown + stoppedEarly : stoppedEarly.stripLeading();
            return new Result.Capture(out, false, null);
        }
        Long lines = store.newlines();
        long newlines = lines != null ? lines : (whole != null ? newlinesIn(whole) : countNewlines(store, size));
        long tailFrom = Math.max(0, size - maxBytes / 2 - 3);
        byte[] head;
        byte[] tail;
        if (whole != null) {
            head = whole;
            tail = java.util.Arrays.copyOfRange(whole, (int) tailFrom, whole.length);
        } else {
            head = store.read(0, Math.min(size, (maxBytes + 1) / 2 + 3));
            tail = store.read(tailFrom, size - tailFrom);
        }
        Ends ends = keepEnds(head, tail, tailFrom, size, maxBytes, maxLines);
        Long total = newlines < 0 || (size > 0 && tail.length == 0) ? null
                : newlines + (tail.length > 0 && tail[tail.length - 1] == 10 ? 0 : 1);
        List<String> parts = new ArrayList<>();
        for (String p : new String[] {new String(ends.start, StandardCharsets.UTF_8), cutNote(ends, total, info.file()),
                new String(ends.end, StandardCharsets.UTF_8)}) {
            if (!p.isEmpty()) parts.add(p.replaceFirst("\\r?\\n$", ""));
        }
        return new Result.Capture(String.join("\n\n", parts) + stoppedEarly, true, null);
    }

    private static long countNewlines(Capture.Store store, long size) {
        if (size == 0) return 0;
        if (size > 16L * 1024 * 1024) return -1;
        return newlinesIn(store.read(0, size));
    }

    /** Upstream {@code splitCharacter}: a multi-byte character crossing {@code cut}, or null. */
    static Split splitCharacter(byte[] bytes, int cut, boolean running) {
        for (int start = cut - 1; start >= Math.max(0, cut - 3); start--) {
            int lead = bytes[start] & 0xff;
            if ((lead & 0xc0) == 0x80) continue;
            if (lead < 0xc2 || lead > 0xf4) return null;
            int end = start + (lead < 0xe0 ? 2 : lead < 0xf0 ? 3 : 4);
            if (end <= cut) return null;
            if (end <= bytes.length) return isUtf8(bytes, start, end) ? new Split(start, end) : null;
            if (running) return new Split(start, -1);
            return null;
        }
        return null;
    }

    private static boolean isUtf8(byte[] bytes, int from, int to) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes, from, to - from));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** A character crossing a byte offset: its start, and its end (-1 while a live file has not yet written it). */
    record Split(int start, int end) {}

    private record Ends(byte[] start, byte[] end, boolean endCutsLine, long cut) {}

    private static Ends keepEnds(byte[] head, byte[] tail, long tailFrom, long size, long maxBytes, long maxLines) {
        long headSize = Math.min(size, (maxBytes + 1) / 2);
        long tailStart = Math.max(0, size - maxBytes / 2);
        int startLen = startEnd(head, (int) headSize, (int) ((maxLines + 1) / 2), headSize == size, tailStart);
        byte[] start = java.util.Arrays.copyOf(head, startLen);
        int from = endStart(tail, (int) (tailStart - tailFrom), (int) (maxLines / 2));
        byte[] end = java.util.Arrays.copyOfRange(tail, from, tail.length);
        boolean endCutsLine = end.length > 0 && tailFrom + from > 0 && tail[from - 1] != 10;
        return new Ends(start, end, endCutsLine, Math.max(0, size - start.length - end.length));
    }

    private static String cutNote(Ends ends, Long total, String file) {
        String size = formatSize(ends.cut());
        if (total == null) return "[" + size + " cut; full output saved to " + file + "]";
        long first = newlinesIn(ends.start()) + 1;
        long endLines = newlinesIn(ends.end()) + (ends.end().length > 0 && ends.end()[ends.end().length - 1] != 10 ? 1 : 0);
        long last = total - endLines + (ends.endCutsLine() ? 1 : 0);
        boolean partly = (ends.start().length > 0 && ends.start()[ends.start().length - 1] != 10) || ends.endCutsLine();
        String range = first == last ? "line " + first : "lines " + first + "-" + last;
        return "[" + (partly ? "part of " : "") + range + " of " + total + " cut (" + size + "); full output saved to " + file + "]";
    }

    static String formatSize(long bytes) {
        double kb = bytes / 1024.0;
        if (kb < 1) return bytes == 1 ? "1 byte" : bytes + " bytes";
        return kb > 1024 ? String.format("%.1f MB", kb / 1024) : Math.round(kb) + " KB";
    }

    private static int startEnd(byte[] bytes, int limit, int count, boolean whole, long tailStart) {
        int bound = Math.min(limit, bytes.length);
        if (bound <= 0) return 0;
        int end = 0;
        for (int line = 0; line < count; line++) {
            int next = indexOf(bytes, (byte) 10, end);
            if (next == -1 || next >= bound) {
                if (whole) return bound;
                if (bound < bytes.length && bytes[bound] == 10 && bound + 1 < tailStart) return bound + 1;
                int lineEnd = lastIndexOf(bytes, (byte) 10, bound - 1) + 1;
                if (lineEnd > bound / 2.0) return lineEnd;
                if (bound < bytes.length && bound - 1 >= 0 && bytes[bound - 1] == 13 && bytes[bound] == 10) return bound - 1;
                Split s = splitCharacter(bytes, bound, false);
                return s != null ? s.start : bound;
            }
            end = next + 1;
        }
        return end;
    }

    private static int endStart(byte[] bytes, int from, int count) {
        int minFrom = Math.min(Math.max(0, from), bytes.length);
        if (count == 0 || minFrom >= bytes.length) return bytes.length;
        int start = bytes.length - (bytes[bytes.length - 1] == 10 ? 1 : 0);
        for (int line = 0; line < count; line++) {
            int previous = start > 0 ? lastIndexOf(bytes, (byte) 10, start - 1) : -1;
            if (previous < minFrom - 1) {
                if (minFrom == 0 || bytes[minFrom - 1] == 10) return minFrom;
                int lineStart = indexOf(bytes, (byte) 10, minFrom) + 1;
                if (lineStart > 0 && lineStart < bytes.length && lineStart - minFrom < (bytes.length - minFrom) / 2.0)
                    return lineStart;
                Split s = splitCharacter(bytes, minFrom, false);
                return s != null && s.end >= 0 ? s.end : minFrom;
            }
            start = previous;
        }
        return start + 1;
    }

    private static int indexOf(byte[] b, byte v, int from) {
        for (int i = Math.max(0, from); i < b.length; i++) if (b[i] == v) return i;
        return -1;
    }

    private static int lastIndexOf(byte[] b, byte v, int from) {
        for (int i = Math.min(from, b.length - 1); i >= 0; i--) if (b[i] == v) return i;
        return -1;
    }

    static long newlinesIn(byte[] bytes) {
        long count = 0;
        for (byte b : bytes) if (b == 10) count++;
        return count;
    }
}
