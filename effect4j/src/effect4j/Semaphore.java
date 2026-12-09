package effect4j;

import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/// Counting semaphore; waiting blocks the virtual thread.
public final class Semaphore {
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final long total;
    private long available;

    private Semaphore(long permits) {
        this.total = permits;
        this.available = permits;
    }

    public static Semaphore makeUnsafe(long permits) {
        return new Semaphore(permits);
    }

    public static <E> Effect<Semaphore, E> make(long permits) {
        return ctx -> Exit.succeed(new Semaphore(permits));
    }

    public static long availablePermits(Semaphore s) {
        s.lock.lock();
        try {
            return s.available;
        } finally {
            s.lock.unlock();
        }
    }

    /// Acquires n permits, blocking until available; returns n.
    public static <E> Effect<Long, E> take(Semaphore s, long n) {
        return ctx -> {
            if (n > s.total) return Exit.die(new IllegalArgumentException("requested " + n + " > capacity " + s.total));
            s.lock.lock();
            try {
                while (s.available < n) s.changed.await();
                s.available -= n;
                return Exit.succeed(n);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Exit.die(ie);
            } finally {
                s.lock.unlock();
            }
        };
    }

    public static <E> Effect<Long, E> release(Semaphore s, long n) {
        return Effect.sync(() -> {
            s.lock.lock();
            try {
                s.available = Math.min(s.total, s.available + n);
                s.changed.signalAll();
                return s.available;
            } finally {
                s.lock.unlock();
            }
        });
    }

    public static <A, E> Effect<A, E> withPermits(Semaphore s, long n, Effect<A, E> eff) {
        return ctx -> {
            Exit<Long, E> acq = Semaphore.<E>take(s, n).runExit(ctx);
            if (!(acq instanceof Exit.Success)) return Exit.retype(acq);
            try {
                return eff.runExit(ctx);
            } finally {
                Semaphore.<E>release(s, n).runExit(ctx);
            }
        };
    }

    public static <A, E> Effect<A, E> withPermit(Semaphore s, Effect<A, E> eff) {
        return withPermits(s, 1, eff);
    }
}
