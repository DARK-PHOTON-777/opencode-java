package opencode.util;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

/** Port of util/src/retry.ts. */
public final class Retry {
  private Retry() {}

  /** Nullable fields mean "use the default" (attempts 3, delay 500, factor 2, maxDelay 10000, retryIf transient). */
  public record RetryOptions(Integer attempts, Long delay, Double factor, Long maxDelay, Predicate<Throwable> retryIf) {
    public static RetryOptions none() {
      return new RetryOptions(null, null, null, null, null);
    }

    public RetryOptions withAttempts(int v) {
      return new RetryOptions(v, delay, factor, maxDelay, retryIf);
    }

    public RetryOptions withDelay(long v) {
      return new RetryOptions(attempts, v, factor, maxDelay, retryIf);
    }

    public RetryOptions withFactor(double v) {
      return new RetryOptions(attempts, delay, v, maxDelay, retryIf);
    }

    public RetryOptions withMaxDelay(long v) {
      return new RetryOptions(attempts, delay, factor, v, retryIf);
    }

    public RetryOptions withRetryIf(Predicate<Throwable> v) {
      return new RetryOptions(attempts, delay, factor, maxDelay, v);
    }
  }

  private static final List<String> transientMessages = List.of(
      "load failed",
      "network connection was lost",
      "network request failed",
      "failed to fetch",
      "econnreset",
      "econnrefused",
      "epipe",
      "etimedout",
      "socket hang up",
      // JVM equivalents of the Node/Bun error codes above.
      "connection reset",
      "connection refused",
      "broken pipe",
      "timed out",
      "unexpected end of file");

  // Generated clients wrap fetch failures and the network detail may sit anywhere along the cause chain.
  private static boolean isTransientError(Throwable error, int depth) {
    if (error == null) return false;
    String code = "";
    try {
      Object c = error.getClass().getMethod("code").invoke(error);
      if (c instanceof String s) code = s;
    } catch (Exception ignored) {
      try {
        Object c = error.getClass().getMethod("getCode").invoke(error);
        if (c instanceof String s) code = s;
      } catch (Exception ignored2) {
      }
    }
    String message = (String.valueOf(error.getMessage()) + " " + code).toLowerCase();
    if (transientMessages.stream().anyMatch(message::contains)) return true;
    if (depth >= 5) return false;
    return isTransientError(error.getCause(), depth + 1);
  }

  public static <T> T retry(Callable<T> operation) throws Exception {
    return retry(operation, RetryOptions.none());
  }

  public static <T> T retry(Callable<T> operation, RetryOptions options) throws Exception {
    int attempts = options.attempts() != null ? options.attempts() : 3;
    long delay = options.delay() != null ? options.delay() : 500;
    double factor = options.factor() != null ? options.factor() : 2;
    long maxDelay = options.maxDelay() != null ? options.maxDelay() : 10_000;
    Predicate<Throwable> retryIf = options.retryIf() != null ? options.retryIf() : e -> isTransientError(e, 0);
    Throwable lastError = null;

    for (int attempt = 0; attempt < attempts; attempt++) {
      try {
        return operation.call();
      } catch (Exception error) {
        lastError = error;
        if (attempt == attempts - 1 || !retryIf.test(error)) throw error;
        Thread.sleep((long) Math.min(delay * Math.pow(factor, attempt), maxDelay));
      }
    }
    if (lastError instanceof Exception e) throw e;
    throw new IllegalStateException("undefined");
  }
}
