package effect4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/// Blocking queue with unbounded / bounded / sliding / dropping strategies.
/// `take` fails with `Queue.DONE` once ended+drained (or shut down), or with the
/// error given to `fail`/`failCauseUnsafe` once drained.
public final class Queue<A, E> {
    /// The end-of-queue signal (`Cause.Done`).
    public static final Cause.Done<Void> DONE = Cause.done();

    private enum Strategy { UNBOUNDED, BOUNDED, SLIDING, DROPPING }

    private final Strategy strategy;
    private final int capacity;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Condition notFull = lock.newCondition();
    private final ArrayDeque<A> items = new ArrayDeque<>();
    private Exit<Object, Object> closed; // null while open; Failure(DONE|error) or Die when closed
    private boolean shutdown;
    volatile Runnable onShutdown;

    private Queue(Strategy s, int capacity) {
        this.strategy = s;
        this.capacity = capacity;
    }

    public static <A, E, X> Effect<Queue<A, E>, X> unbounded() {
        return ctx -> Exit.succeed(new Queue<>(Strategy.UNBOUNDED, Integer.MAX_VALUE));
    }

    public static <A, E, X> Effect<Queue<A, E>, X> bounded(int capacity) {
        return ctx -> Exit.succeed(new Queue<>(Strategy.BOUNDED, capacity));
    }

    public static <A, E, X> Effect<Queue<A, E>, X> sliding(int capacity) {
        return ctx -> Exit.succeed(new Queue<>(Strategy.SLIDING, capacity));
    }

    public static <A, E, X> Effect<Queue<A, E>, X> dropping(int capacity) {
        return ctx -> Exit.succeed(new Queue<>(Strategy.DROPPING, capacity));
    }

    public static <A, E> Queue<A, E> unboundedUnsafe() {
        return new Queue<>(Strategy.UNBOUNDED, Integer.MAX_VALUE);
    }

    public static <A, E> Queue<A, E> slidingUnsafe(int capacity) {
        return new Queue<>(Strategy.SLIDING, capacity);
    }

    /// Non-blocking offer; returns false if dropped/closed/full. For BOUNDED a full queue returns false
    /// (use `offer` to block).
    public static <A, E> boolean offerUnsafe(Queue<A, E> q, A a) {
        q.lock.lock();
        try {
            if (q.closed != null) return false;
            if (q.items.size() >= q.capacity) {
                switch (q.strategy) {
                    case SLIDING -> q.items.pollFirst();
                    default -> {
                        return false;
                    }
                }
            }
            q.items.addLast(a);
            q.notEmpty.signal();
            return true;
        } finally {
            q.lock.unlock();
        }
    }

    /// Blocks while a BOUNDED queue is full; other strategies never block.
    public static <A, E, X> Effect<Boolean, X> offer(Queue<A, E> q, A a) {
        return ctx -> {
            q.lock.lock();
            try {
                if (q.strategy == Strategy.BOUNDED) {
                    while (q.closed == null && q.items.size() >= q.capacity) q.notFull.await();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Exit.die(ie);
            } finally {
                q.lock.unlock();
            }
            return Exit.succeed(offerUnsafe(q, a));
        };
    }

    public static <A, E, X> Effect<List<A>, X> offerAll(Queue<A, E> q, Iterable<A> as) {
        return Effect.sync(() -> {
            List<A> rejected = new ArrayList<>();
            for (A a : as) if (!offerUnsafe(q, a)) rejected.add(a);
            return rejected;
        });
    }

    public static <A, E> Effect<A, Object> take(Queue<A, E> q) {
        return ctx -> {
            q.lock.lock();
            try {
                while (true) {
                    if (!q.items.isEmpty()) {
                        A a = q.items.pollFirst();
                        q.notFull.signal();
                        return Exit.succeed(a);
                    }
                    if (q.closed != null) return Exit.retype(q.closed);
                    q.notEmpty.await();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Exit.die(ie);
            } finally {
                q.lock.unlock();
            }
        };
    }

    public static <A, E, X> Effect<Option<A>, X> poll(Queue<A, E> q) {
        return Effect.sync(() -> {
            q.lock.lock();
            try {
                A a = q.items.pollFirst();
                if (a != null) q.notFull.signal();
                return Option.fromNullable(a);
            } finally {
                q.lock.unlock();
            }
        });
    }

    /// Removes and returns everything currently queued.
    public static <A, E, X> Effect<List<A>, X> clear(Queue<A, E> q) {
        return Effect.sync(() -> {
            q.lock.lock();
            try {
                List<A> out = new ArrayList<>(q.items);
                q.items.clear();
                q.notFull.signalAll();
                return out;
            } finally {
                q.lock.unlock();
            }
        });
    }

    public static <A, E, X> Effect<Integer, X> size(Queue<A, E> q) {
        return Effect.sync(() -> {
            q.lock.lock();
            try {
                return q.items.size();
            } finally {
                q.lock.unlock();
            }
        });
    }

    private static <A, E> boolean close(Queue<A, E> q, Exit<Object, Object> how) {
        q.lock.lock();
        try {
            if (q.closed != null) return false;
            q.closed = how;
            q.notEmpty.signalAll();
            q.notFull.signalAll();
            return true;
        } finally {
            q.lock.unlock();
        }
    }

    public static <A, E> boolean endUnsafe(Queue<A, E> q) {
        return close(q, Exit.fail(DONE));
    }

    public static <A, E, X> Effect<Boolean, X> end(Queue<A, E> q) {
        return Effect.sync(() -> endUnsafe(q));
    }

    @SuppressWarnings("unchecked")
    public static <A, E> boolean failCauseUnsafe(Queue<A, E> q, Cause<E> cause) {
        return close(q, Exit.<Object, Object>failCause((Cause<Object>) cause));
    }

    public static <A, E, X> Effect<Boolean, X> failCause(Queue<A, E> q, Cause<E> cause) {
        return Effect.sync(() -> failCauseUnsafe(q, cause));
    }

    public static <A, E, X> Effect<Boolean, X> fail(Queue<A, E> q, E e) {
        return Effect.sync(() -> failCauseUnsafe(q, Cause.fail(e)));
    }

    /// Drops queued items and makes every taker fail with DONE.
    public static <A, E> boolean shutdownUnsafe(Queue<A, E> q) {
        boolean first;
        q.lock.lock();
        try {
            first = !q.shutdown;
            q.shutdown = true;
            q.items.clear();
            q.closed = Exit.fail(DONE);
            q.notEmpty.signalAll();
            q.notFull.signalAll();
        } finally {
            q.lock.unlock();
        }
        Runnable r = q.onShutdown;
        if (first && r != null) r.run();
        return first;
    }

    public static <A, E, X> Effect<Boolean, X> shutdown(Queue<A, E> q) {
        return Effect.sync(() -> shutdownUnsafe(q));
    }

    public static <A, E> boolean isShutdown(Queue<A, E> q) {
        q.lock.lock();
        try {
            return q.shutdown;
        } finally {
            q.lock.unlock();
        }
    }
}
