package opencode.util;

import effect4j.Context;
import effect4j.Duration;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Stream;
import effect4j.Tagged;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Port of util/src/process.ts (namespace {@code AppProcess}).
 *
 * <p>Upstream builds on Effect's {@code ChildProcessSpawner} (effect/process, node:child_process). Here a command runs
 * through {@link ProcessBuilder}; the spawner's own service surface is not exposed, only {@link Interface#run} and
 * {@link Interface#runStream}. Command {@code stdin} accepts "ignore" (closed at once, the default), "pipe" (same),
 * "inherit", or null. {@code RunOptions.stdin} is content: a String, a byte[] or an effect4j Stream of byte[] (collected
 * before the process starts, where upstream streams it in).
 *
 * <p>The upstream {@code node} layer graph wiring (CrossSpawnSpawner, makeGlobalNode) is not ported; {@link #layer()}
 * is the Java equivalent.
 */
public final class AppProcess {
  private AppProcess() {}

  /** Upstream {@code AppProcessError}. {@code message} reproduces the upstream text. */
  public static final class AppProcessError extends RuntimeException implements Tagged {
    private final String command;
    private final Integer exitCode;
    private final String stderr;
    private final Object cause;

    public AppProcessError(String command, Integer exitCode, String stderr, Object cause) {
      super(message(command, exitCode, stderr, cause), cause instanceof Throwable t ? t : null);
      this.command = command;
      this.exitCode = exitCode;
      this.stderr = stderr;
      this.cause = cause;
    }

    public AppProcessError(String command, Object cause) {
      this(command, null, null, cause);
    }

    public String command() {
      return command;
    }

    public Integer exitCode() {
      return exitCode;
    }

    public String stderr() {
      return stderr;
    }

    public Object cause() {
      return cause;
    }

    @Override
    public String _tag() {
      return "AppProcessError";
    }

    private static String message(String command, Integer exitCode, String stderr, Object cause) {
      String trimmed = stderr == null ? "" : stderr.strip();
      String causeText = cause instanceof Throwable t ? t.getMessage() : cause == null ? null : String.valueOf(cause);
      String detail = !trimmed.isEmpty() ? trimmed : causeText;
      String status = exitCode == null ? "" : " (exit " + exitCode + ")";
      return "Command failed" + status + ": " + command + (detail == null || detail.isEmpty() ? "" : ": " + detail);
    }
  }

  /**
   * Upstream {@code ChildProcess.Command} (a StandardCommand). {@code stdin} is a mode ("ignore", "pipe", "inherit") or
   * null; {@code env} is merged over the inherited environment when {@code extendEnv} is true.
   */
  public record Command(String command, List<String> args, String cwd, Map<String, String> env, boolean extendEnv,
      Object stdin) {}

  /**
   * Upstream {@code RunOptions}. {@code stdin} is content (String, byte[] or Stream of byte[]); a null value leaves the
   * command's own stdin in place.
   */
  public record RunOptions(Object stdin, Long maxOutputBytes, Boolean combineOutput, Long maxErrorBytes,
      Abort.AbortSignal signal, Duration timeout) {
    public RunOptions(Object stdin, Long maxOutputBytes) {
      this(stdin, maxOutputBytes, null, null, null, null);
    }
  }

  /** Upstream {@code RunStreamOptions}. */
  public record RunStreamOptions(Abort.AbortSignal signal, Boolean includeStderr, List<Integer> okExitCodes,
      Long maxErrorBytes) {}

  /** Upstream {@code RunResult}. {@code output} is set only when output is combined. */
  public record RunResult(String command, int exitCode, byte[] output, byte[] stdout, byte[] stderr,
      Boolean outputTruncated, boolean stdoutTruncated, boolean stderrTruncated) {}

  /** The Java form of upstream {@code Interface} (the ChildProcessSpawner surface is not exposed). */
  public interface Interface {
    Effect<RunResult, Object> run(Command command, RunOptions options);

    Stream<String, Object> runStream(Command command, RunStreamOptions options);
  }

  /** Upstream {@code AppProcess.Service}. */
  public static final Context.Key<Interface> Service = new Context.Key<>("@opencode/AppProcess", Interface.class);

  /** Java equivalent of upstream {@code AppProcess.node}. */
  public static Layer<Interface> layer() {
    return Layer.sync(Service, Live::new);
  }

  public static Effect<RunResult, Object> requireSuccess(RunResult result) {
    return requireExitIn(List.of(0)).apply(result);
  }

  public static Function<RunResult, Effect<RunResult, Object>> requireExitIn(List<Integer> codes) {
    return result -> codes.contains(result.exitCode())
        ? Effect.<RunResult, Object>succeed(result)
        : Effect.<RunResult, Object>fail(new AppProcessError(result.command(), result.exitCode(),
            new String(result.stderr(), StandardCharsets.UTF_8), null));
  }

  static String describeCommand(Command command) {
    List<String> args = command.args() == null ? List.of() : command.args();
    return args.isEmpty() ? command.command() : command.command() + " " + String.join(" ", args);
  }

  /** Upstream {@code abortError}: the signal's reason when it is an Error, otherwise an AbortError. */
  static Throwable abortError(Abort.AbortSignal signal) {
    Object reason = signal.reason();
    if (reason instanceof Throwable t) return t;
    return new Abort.DOMException("Aborted", "AbortError");
  }

  static AppProcessError wrapError(String description, Object cause) {
    return cause instanceof AppProcessError e ? e : new AppProcessError(description, cause);
  }

  /** Output bytes read from a stream, keeping at most {@code max} of them. */
  record Collected(byte[] bytes, boolean truncated) {}

  static Collected collect(InputStream in, Long max) throws IOException {
    ByteArrayOutputStream kept = new ByteArrayOutputStream();
    long total = 0;
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) != -1) {
      if (max == null) {
        kept.write(buf, 0, n);
      } else {
        long remaining = max - total;
        if (remaining > 0) kept.write(buf, 0, (int) Math.min(remaining, n));
      }
      total += n;
    }
    return new Collected(kept.toByteArray(), max != null && total > max);
  }

  static CompletableFuture<Collected> collectAsync(InputStream in, Long max) {
    return CompletableFuture.supplyAsync(() -> {
      try {
        return collect(in, max);
      } catch (IOException e) {
        throw new java.io.UncheckedIOException(e);
      }
    });
  }

  /** Upstream {@code normalizeStdin}: content is written, then the pipe is closed. */
  static byte[] contentBytes(Object input) {
    if (input instanceof byte[] b) return b;
    return String.valueOf(input).getBytes(StandardCharsets.UTF_8);
  }

  /**
   * The environment that {@code extendEnv} commands inherit: this JVM's environment with {@link #setProcessEnv} changes
   * applied, which is how upstream's {@code process.env} mutations reach child processes.
   */
  private static final Map<String, String> PROCESS_ENV_OVERLAY = new ConcurrentHashMap<>();
  private static final Set<String> PROCESS_ENV_REMOVED = ConcurrentHashMap.newKeySet();

  /** Upstream {@code process.env[key]}: the value a spawned child would inherit, or null when unset. */
  public static String getProcessEnv(String key) {
    if (PROCESS_ENV_REMOVED.contains(key)) return null;
    String value = PROCESS_ENV_OVERLAY.get(key);
    return value != null ? value : System.getenv(key);
  }

  /** Upstream {@code process.env[key] = value}, or {@code delete process.env[key]} when value is null. */
  public static void setProcessEnv(String key, String value) {
    if (value == null) {
      PROCESS_ENV_OVERLAY.remove(key);
      PROCESS_ENV_REMOVED.add(key);
    } else {
      PROCESS_ENV_REMOVED.remove(key);
      PROCESS_ENV_OVERLAY.put(key, value);
    }
  }

  static Map<String, String> processEnv() {
    Map<String, String> env = new HashMap<>(System.getenv());
    env.putAll(PROCESS_ENV_OVERLAY);
    PROCESS_ENV_REMOVED.forEach(env::remove);
    return env;
  }

  /**
   * Starts the process as described by {@code command} (cwd, env, combined output). The command's {@code inherit}
   * stdin mode applies only when no RunOptions content replaces it.
   */
  static Process start(Command command, boolean hasContent, boolean combineOutput) throws IOException {
    List<String> argv = new ArrayList<>();
    argv.add(command.command());
    if (command.args() != null) argv.addAll(command.args());
    ProcessBuilder builder = new ProcessBuilder(argv);
    if (command.cwd() != null) builder.directory(new File(command.cwd()));
    Map<String, String> env = builder.environment();
    env.clear();
    if (command.extendEnv()) env.putAll(processEnv());
    if (command.env() != null) env.putAll(command.env());
    builder.redirectErrorStream(combineOutput);
    if ("inherit".equals(command.stdin()) && !hasContent) {
      builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
    }
    return builder.start();
  }

  /** Writes the stdin content (or nothing) and closes the pipe, so the child sees EOF. */
  static void feedStdin(Process process, byte[] content) {
    try (OutputStream out = process.getOutputStream()) {
      if (content != null) out.write(content);
    } catch (IOException ignored) {
      // the child may exit without reading its stdin
    }
  }

  static final class Live implements Interface {
    @Override
    public Effect<RunResult, Object> run(Command command, RunOptions options) {
      String description = describeCommand(command);
      Object optionStdin = options == null ? null : options.stdin();
      if (optionStdin instanceof Stream<?, ?> s) {
        // Upstream streams the input into the child; here it is collected first.
        @SuppressWarnings("unchecked")
        Stream<byte[], Object> bytes = (Stream<byte[], Object>) s;
        return Stream.runCollect(bytes)
            .flatMap(chunks -> runNow(command, options, description, concat(chunks)));
      }
      return runNow(command, options, description, optionStdin == null ? null : contentBytes(optionStdin));
    }

    private static byte[] concat(List<byte[]> chunks) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      for (byte[] c : chunks) out.writeBytes(c);
      return out.toByteArray();
    }

    private static Effect<RunResult, Object> runNow(Command command, RunOptions options, String description,
        byte[] content) {
      return Effect.tryCatch(() -> execute(command, options, description, content),
          t -> (Object) wrapError(description, t));
    }

    private static RunResult execute(Command command, RunOptions options, String description, byte[] content)
        throws Exception {
      Abort.AbortSignal signal = options == null ? null : options.signal();
      if (signal != null && signal.aborted()) throw wrapError(description, abortError(signal));
      boolean combine = options != null && Boolean.TRUE.equals(options.combineOutput());
      Long maxOutput = options == null ? null : options.maxOutputBytes();
      Long maxError = options == null ? null : options.maxErrorBytes();
      Process process = start(command, content != null, combine);
      CompletableFuture<Collected> out = collectAsync(process.getInputStream(), maxOutput);
      CompletableFuture<Collected> err = combine ? null : collectAsync(process.getErrorStream(), maxError);
      feedStdin(process, content);
      if (signal != null) signal.onAbort(reason -> process.destroyForcibly());
      if (options != null && options.timeout() != null && Duration.isFinite(options.timeout())) {
        boolean finished = process.waitFor(Duration.toMillis(options.timeout()), TimeUnit.MILLISECONDS);
        if (!finished) {
          process.destroyForcibly();
          throw wrapError(description, new RuntimeException("Timed out"));
        }
      } else {
        process.waitFor();
      }
      if (signal != null && signal.aborted()) throw wrapError(description, abortError(signal));
      int exitCode = process.exitValue();
      Collected o = out.join();
      if (combine) {
        return new RunResult(description, exitCode, o.bytes(), new byte[0], new byte[0], o.truncated(), false,
            false);
      }
      Collected e = err.join();
      return new RunResult(description, exitCode, null, o.bytes(), e.bytes(), null, o.truncated(), e.truncated());
    }

    @Override
    public Stream<String, Object> runStream(Command command, RunStreamOptions options) {
      String description = describeCommand(command);
      List<Integer> okExitCodes = options == null ? null : options.okExitCodes();
      boolean includeStderr = options != null && Boolean.TRUE.equals(options.includeStderr());
      return Stream.unwrap(Effect.<Stream<String, Object>, Object>tryCatch(() -> {
        Process process = start(command, false, includeStderr);
        CompletableFuture<Collected> stderr = includeStderr ? null
            : collectAsync(process.getErrorStream(), options == null ? null : options.maxErrorBytes());
        feedStdin(process, null);
        if (options != null && options.signal() != null) {
          options.signal().onAbort(reason -> process.destroyForcibly());
        }
        Stream<byte[], Object> bytes = Stream.fromInputStream(
            () -> process.getInputStream(), t -> (Object) wrapError(description, t), 8192);
        Stream<String, Object> lines = Stream.filter(
            Stream.splitLines(Stream.decodeText(bytes)), line -> !line.isEmpty());
        Stream<String, Object> tail = Stream.unwrap(Effect.<Stream<String, Object>, Object>tryCatch(() -> {
          int code = process.waitFor();
          if (options != null && options.signal() != null && options.signal().aborted()) {
            throw wrapError(description, abortError(options.signal()));
          }
          if (okExitCodes != null && !okExitCodes.isEmpty() && !okExitCodes.contains(code)) {
            String text = stderr == null ? "" : new String(stderr.join().bytes(), StandardCharsets.UTF_8);
            return Stream.<String, Object>fail(new AppProcessError(description, code, text, null));
          }
          return Stream.<String, Object>empty();
        }, t -> (Object) wrapError(description, t)));
        return Stream.concat(lines, tail);
      }, t -> (Object) wrapError(description, t)));
    }
  }
}
