package opencode.core;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import opencode.util.Hash;

/**
 * Port of shared-cache.ts (namespace {@code SharedCache}). A keyed, time-based cache with single-flight loads.
 *
 * <p>PARTIAL: the upstream Effect layer (fiber-forked loads, interruption that keeps the load running for other
 * joiners, Scope-driven entry eviction) is simplified. The first caller of a key runs the load on its own thread
 * (retrying transient failures with 1s/2s/4s waits through {@link Service#sleeper}); concurrent callers block on a
 * shared future. Time comes from {@link Service#clock} so the retry and freshness rules are testable.
 */
public final class SharedCache {
    private SharedCache() {}

    /** How long a result stays fresh, and how often callers refresh, unless a caller passes its own. */
    public static final Duration INTERVAL = Duration.ofMinutes(10);

    /** Upstream {@code Input}. {@code interval} null means {@link #INTERVAL}. */
    public record Input<A, E>(String key, Effect<A, E> load, Duration interval, boolean force) {
        public Input(String key, Effect<A, E> load) {
            this(key, load, null, false);
        }
    }

    /** Upstream {@code Interface}. */
    public interface Interface {
        <A, E> Effect<A, E> get(Input<A, E> input);
    }

    /** Upstream {@code Service} tag (id {@code @opencode/SharedCache}). */
    public static final Context.Service<Interface> Service = Context.Service.of("@opencode/SharedCache", Interface.class);

    /** A short, one-way stand-in for a secret in a cache key, so a secret changed in place loads again. */
    public static String fingerprint(String secret) {
        return Hash.sha256(secret).substring(0, 16);
    }

    /**
     * Upstream {@code transient}: network errors, timeouts and HTTP 408, 429, 500, 502, 503 or 504. Java callers
     * describe HTTP failures with {@link HttpError} and transport failures with {@link TransportError}.
     */
    public static boolean transient_(Object error) {
        if (error instanceof java.util.concurrent.TimeoutException) return true;
        if (error instanceof TransportError) return true;
        if (error instanceof HttpError h) {
            return switch (h.status()) {
                case 408, 429, 500, 502, 503, 504 -> true;
                default -> false;
            };
        }
        return false;
    }

    /** A non-2xx HTTP response, as {@code HttpClientError.StatusCodeError}. */
    public record HttpError(int status) {}

    /** A connection-level failure, as {@code HttpClientError.TransportError}. */
    public record TransportError(String message) {}

    private static final long UNREAD_MS = Duration.ofHours(24).toMillis();

    private static final class Entry {
        Exit<Object, Object> last;
        long lastTime;
        CompletableFuture<Void> loading;
        long read;
        long unread;
    }

    /**
     * The cache implementation. {@code clock} returns epoch millis; {@code sleeper} waits for a retry delay.
     */
    public static final class Service_ implements Interface {
        private final LongSupplier clock;
        private final Consumer<Duration> sleeper;
        private final Map<String, Entry> entries = new HashMap<>();

        public Service_(LongSupplier clock, Consumer<Duration> sleeper) {
            this.clock = clock;
            this.sleeper = sleeper;
        }

        public Service_() {
            this(System::currentTimeMillis, d -> {
                try {
                    Thread.sleep(d.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        @Override
        public <A, E> Effect<A, E> get(Input<A, E> input) {
            // Lazy like the upstream Effect: nothing is read or loaded until the effect runs.
            return Effect.suspend(() -> doGet(input));
        }

        @SuppressWarnings("unchecked")
        private synchronized <A, E> Effect<A, E> doGet(Input<A, E> input) {
            long now = clock.getAsLong();
            long age = (input.interval() != null ? input.interval() : INTERVAL).toMillis();
            entries.entrySet().removeIf(e -> e.getValue().loading == null && now - e.getValue().read > e.getValue().unread);
            Entry entry = entries.computeIfAbsent(input.key(), k -> {
                Entry e = new Entry();
                e.read = now;
                e.unread = UNREAD_MS;
                return e;
            });
            entry.read = now;
            // A caller refreshing less often than daily must never find its entry dropped between two of its refreshes.
            entry.unread = Math.max(entry.unread, 2 * age);
            Exit<Object, Object> last = entry.last;
            if (!input.force() && last != null && now - entry.lastTime < age) {
                return fromExit((Exit<A, E>) last);
            }
            if (entry.loading != null) {
                // Re-entered while this key's load is running (same thread): there is nothing to join yet.
                return entry.last != null ? fromExit((Exit<A, E>) entry.last) : Effect.die(new IllegalStateException("load in flight"));
            }
            entry.loading = new CompletableFuture<>();
            Exit<Object, Object> exit;
            try {
                exit = start(input.key(), entry, (Effect<Object, Object>) input.load());
            } finally {
                entry.loading = null;
            }
            return fromExit((Exit<A, E>) exit);
        }

        private Exit<Object, Object> start(String key, Entry entry, Effect<Object, Object> load) {
            Exit<Object, Object> exit = null;
            Duration wait = Duration.ofSeconds(1);
            for (int attempt = 0; ; attempt++) {
                exit = load.runExit(Eff.current());
                boolean retry = exit instanceof Exit.Failure<Object, Object> f && attempt < 3 && transient_(f.error());
                if (!retry) break;
                sleeper.accept(wait);
                wait = wait.multipliedBy(2);
            }
            entry.read = clock.getAsLong();
            if (exit instanceof Exit.Die<Object, Object>) return exit;
            Exit<Object, Object> previous = entry.last;
            boolean keepPrevious = exit instanceof Exit.Failure<Object, Object> && previous instanceof Exit.Success<Object, Object>;
            entry.last = keepPrevious ? previous : exit;
            entry.lastTime = entry.read;
            return entry.last;
        }

        /** The number of cached keys, for tests. */
        public synchronized int size() {
            return entries.size();
        }
    }

    @SuppressWarnings("unchecked")
    private static <A, E> Effect<A, E> fromExit(Exit<A, E> exit) {
        return switch (exit) {
            case Exit.Success<A, E> s -> Effect.succeed(s.value());
            case Exit.Failure<A, E> f -> Effect.fail(f.error());
            case Exit.Die<A, E> d -> Effect.die(d.defect());
        };
    }

    /** Upstream {@code node}: a global cache service. */
    public static Service_ node() {
        return new Service_();
    }
}
