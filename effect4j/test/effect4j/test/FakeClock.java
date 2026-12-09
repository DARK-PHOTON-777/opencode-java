package effect4j.test;

import effect4j.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/// TestClock equivalent: installs a controllable time source into {@link effect4j.Clock}.
/// Note: only time reads are faked; `Effect.sleep` still sleeps for real.
/// Use try-with-resources (restores the system clock) or rely on T.live cleanup.
public final class FakeClock implements AutoCloseable {
    private final AtomicLong now;

    private FakeClock(long startMillis) {
        this.now = new AtomicLong(startMillis);
    }

    public static FakeClock install() {
        return install(0L);
    }

    public static FakeClock install(long startMillis) {
        FakeClock c = new FakeClock(startMillis);
        Clock.set(c.now::get);
        T.onCleanup(Clock::reset);
        return c;
    }

    public long now() {
        return now.get();
    }

    public FakeClock setTime(long millis) {
        now.set(millis);
        return this;
    }

    /// `TestClock.adjust`
    public FakeClock adjust(Duration d) {
        now.addAndGet(d.toMillis());
        return this;
    }

    public FakeClock adjust(long millis) {
        now.addAndGet(millis);
        return this;
    }

    @Override
    public void close() {
        Clock.reset();
    }
}
