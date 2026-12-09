package effect4j;

import java.util.function.LongSupplier;

/// Effect `Clock` module with a test-overridable time source.
public final class Clock {
    private Clock() {}

    private static final LongSupplier SYSTEM = System::currentTimeMillis;
    private static volatile LongSupplier source = SYSTEM;

    /// Overrides the clock (tests). Pair with reset().
    public static void set(LongSupplier s) {
        source = s == null ? SYSTEM : s;
    }

    public static void reset() {
        source = SYSTEM;
    }

    /// Plain current time, honouring the override.
    public static long nowMillis() {
        return source.getAsLong();
    }

    public static <E> Effect<Long, E> currentTimeMillis() {
        return ctx -> Exit.succeed(nowMillis());
    }

    public static <E> Effect<Long, E> currentTimeNanos() {
        return ctx -> Exit.succeed(nowMillis() * 1_000_000L);
    }
}
