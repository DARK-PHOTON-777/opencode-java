package opencode.core.util;

import java.util.function.Supplier;

/** Port of util/lazy.ts. */
public final class Lazy {
    private Lazy() {}

    /** Memoizes {@code fn}; it runs at most once (a throwing fn is not retried, like upstream). */
    public static <T> Supplier<T> lazy(Supplier<T> fn) {
        Object[] state = new Object[2]; // [0] = loaded flag, [1] = value
        return () -> {
            synchronized (state) {
                if (state[0] != null) return cast(state[1]);
                state[0] = Boolean.TRUE;
                state[1] = fn.get();
                return cast(state[1]);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }
}
