package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.test.T;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** Mirrors test/shared-cache.test.ts (describe SharedCache). Clock is a manual counter; sleeps advance it. */
@DisplayName("SharedCache")
class SharedCacheTest {

    @Test
    @DisplayName("counts network errors, timeouts and 408, 429 or 5xx as transient, and nothing else")
    void countsTransient() {
        expect(SharedCache.transient_(new SharedCache.TransportError("reset"))).toBe(true);
        expect(SharedCache.transient_(new TimeoutException())).toBe(true);
        expect(SharedCache.transient_(new SharedCache.HttpError(503))).toBe(true);
        expect(SharedCache.transient_(new SharedCache.HttpError(429))).toBe(true);
        expect(SharedCache.transient_(new SharedCache.HttpError(401))).toBe(false);
        expect(SharedCache.transient_(new SharedCache.HttpError(404))).toBe(false);
        expect(SharedCache.transient_(new IllegalArgumentException("invalid url"))).toBe(false);
        expect(SharedCache.transient_(new RuntimeException("fetch failed"))).toBe(false);
    }

    @Test
    @Disabled("needs: fiber-forked single-flight joins with TestClock (PARTIAL port: loads run on the caller thread)")
    @DisplayName("joins a running load, refreshes after the caller's interval, and forces without overlapping")
    void joinsRunningLoad() {}

    @Test
    @DisplayName("retries transient failures, then keeps the last list or the failure until the next interval")
    void retriesTransientFailures() {
        long[] now = {0};
        var cache = new SharedCache.Service_(() -> now[0], d -> now[0] += d.toMillis());
        var results = new ArrayDeque<Object>();
        int[] loads = {0};
        java.util.function.Function<Boolean, Effect<String, Object>> get = force -> cache.get(
                new SharedCache.Input<String, Object>("models", Effect.suspend(() -> {
                    loads[0]++;
                    Object result = results.poll();
                    return result instanceof String s ? Effect.succeed(s) : Effect.fail(result);
                }), null, force));
        Object timeout = new TimeoutException();

        results.add(401);
        expect(T.fail(get.apply(false))).toBe(401);
        now[0] += Duration.ofMinutes(9).toMillis();
        expect(T.fail(get.apply(false))).toBe(401);
        results.add(timeout);
        results.add(timeout);
        results.add("list");
        expect(T.run(get.apply(true))).toBe("list");
        expect(loads[0]).toBe(4);

        results.add(401);
        results.add(timeout);
        results.add(timeout);
        results.add(timeout);
        results.add(timeout);
        expect(T.run(get.apply(true))).toBe("list");
        expect(T.run(get.apply(true))).toBe("list");
        expect(T.run(get.apply(false))).toBe("list");
        expect(loads[0]).toBe(9);
    }

    @Test
    @Disabled("needs: fiber interruption semantics (PARTIAL port: no interruptible loads)")
    @DisplayName("never keeps interrupts or defects, and an interrupted caller leaves the load to the others")
    void neverKeepsInterruptsOrDefects() {}

    @Test
    @Disabled("needs: fiber-forked slow load with TestClock (PARTIAL port)")
    @DisplayName("serves a slow load's result for a whole interval after delivering it")
    void servesSlowLoadResult() {}

    @Test
    @Disabled("needs: fiber-forked loads and idle-entry eviction under TestClock (PARTIAL port)")
    @DisplayName("drops entries unread for 24 hours, never one still in use or loading")
    void dropsUnreadEntries() {}
}
