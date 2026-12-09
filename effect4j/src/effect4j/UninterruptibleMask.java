package effect4j;

import java.lang.reflect.Field;
import java.util.function.Function;

/**
 * Shim: {@code Effect.uninterruptibleMask}. The body receives {@code restore}, which runs an effect with the
 * interruptibility the fiber had when the mask was entered.
 */
public final class UninterruptibleMask {
    private UninterruptibleMask() {}

    /** Restores the interruptibility captured at mask entry. */
    public interface Restore {
        <A, E> Effect<A, E> apply(Effect<A, E> effect);
    }

    private static boolean currentlyUninterruptible() {
        try {
            Field cur = Fiber.class.getDeclaredField("CURRENT");
            cur.setAccessible(true);
            Object fiber = ((ThreadLocal<?>) cur.get(null)).get();
            if (fiber == null) return false;
            Field depth = Fiber.class.getDeclaredField("depth");
            depth.setAccessible(true);
            Field lock = Fiber.class.getDeclaredField("lock");
            lock.setAccessible(true);
            synchronized (lock.get(fiber)) {
                return depth.getInt(fiber) > 0;
            }
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    public static <A, E> Effect<A, E> uninterruptibleMask(Function<Restore, Effect<A, E>> body) {
        return ctx -> {
            boolean was = currentlyUninterruptible();
            Restore restore = new Restore() {
                @Override
                public <A2, E2> Effect<A2, E2> apply(Effect<A2, E2> effect) {
                    return was ? effect.uninterruptible() : effect.interruptible();
                }
            };
            return Effect.<A, E>uninterruptible(body.apply(restore)).runExit(ctx);
        };
    }
}
