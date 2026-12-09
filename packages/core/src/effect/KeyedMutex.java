package opencode.core.effect;

import effect4j.Effect;
import effect4j.Semaphore;
import java.util.HashMap;
import java.util.Map;

/** Port of core/src/effect/keyed-mutex.ts (namespace KeyedMutex). */
public final class KeyedMutex {
    private KeyedMutex() {}

    /** `withLock(key)` returns this; apply it to an effect. */
    public interface Locked {
        <A, E> Effect<A, E> apply(Effect<A, E> effect);
    }

    public interface Mutex<Key> {
        <E> Effect<Integer, E> size();

        Locked withLock(Key key);

        default <A, E> Effect<A, E> withLock(Key key, Effect<A, E> effect) {
            return withLock(key).apply(effect);
        }
    }

    private static final class Entry {
        final Semaphore semaphore = Semaphore.makeUnsafe(1);
        int users = 0;
    }

    /**
     * Creates an in-memory mutex with one lock per key. Entries are removed when no holder or waiter remains.
     * `users` counts holders and waiters so an entry is not removed while a waiter will reuse it.
     */
    public static <Key> Mutex<Key> makeUnsafe() {
        Map<Key, Entry> locks = new HashMap<>();
        return new Mutex<>() {
            @Override
            public <E> Effect<Integer, E> size() {
                return Effect.sync(() -> {
                    synchronized (locks) {
                        return locks.size();
                    }
                });
            }

            @Override
            public Locked withLock(Key key) {
                return new Locked() {
                    @Override
                    public <A, E> Effect<A, E> apply(Effect<A, E> effect) {
                        return Effect.suspend(() -> {
                            Entry entry;
                            synchronized (locks) {
                                entry = locks.computeIfAbsent(key, k -> new Entry());
                                entry.users++;
                            }
                            return Semaphore.withPermit(entry.semaphore, effect).ensuring(Effect.sync(() -> {
                                synchronized (locks) {
                                    entry.users--;
                                    if (entry.users == 0) locks.remove(key);
                                }
                                return null;
                            }));
                        });
                    }
                };
            }
        };
    }

    /** Creates an in-memory keyed mutex inside an Effect workflow. */
    public static <Key, E> Effect<Mutex<Key>, E> make() {
        return Effect.sync(KeyedMutex::<Key>makeUnsafe);
    }
}
