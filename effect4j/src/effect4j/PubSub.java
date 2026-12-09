package effect4j;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/// Broadcast hub: every subscriber gets its own Queue and sees messages published after it subscribed.
public final class PubSub<A> {
    private final List<Queue<A, Object>> subs = new CopyOnWriteArrayList<>();
    private final int slidingCapacity; // <=0: unbounded subscriber queues
    private volatile boolean shutdown;

    private PubSub(int slidingCapacity) {
        this.slidingCapacity = slidingCapacity;
    }

    public static <A, E> Effect<PubSub<A>, E> unbounded() {
        return ctx -> Exit.succeed(new PubSub<>(0));
    }

    public static <A, E> Effect<PubSub<A>, E> sliding(int capacity) {
        return ctx -> Exit.succeed(new PubSub<>(capacity));
    }

    public static <A> PubSub<A> unboundedUnsafe() {
        return new PubSub<>(0);
    }

    public static <A> boolean publishUnsafe(PubSub<A> ps, A a) {
        if (ps.shutdown) return false;
        for (Queue<A, Object> q : ps.subs) Queue.offerUnsafe(q, a);
        return true;
    }

    public static <A, E> Effect<Boolean, E> publish(PubSub<A> ps, A a) {
        return Effect.sync(() -> publishUnsafe(ps, a));
    }

    /// Subscribes; the returned queue is removed from the hub when shut down. (No Scope in effect4j:
    /// callers shut the subscription queue down themselves, or shut the whole PubSub down.)
    public static <A, E> Effect<Queue<A, Object>, E> subscribe(PubSub<A> ps) {
        return Effect.sync(() -> {
            Queue<A, Object> q = ps.slidingCapacity > 0 ? Queue.slidingUnsafe(ps.slidingCapacity) : Queue.unboundedUnsafe();
            if (ps.shutdown) {
                Queue.shutdownUnsafe(q);
                return q;
            }
            q.onShutdown = () -> ps.subs.remove(q);
            ps.subs.add(q);
            return q;
        });
    }

    public static <A, E> Effect<Boolean, E> shutdown(PubSub<A> ps) {
        return Effect.sync(() -> {
            if (ps.shutdown) return false;
            ps.shutdown = true;
            for (Queue<A, Object> q : List.copyOf(ps.subs)) Queue.shutdownUnsafe(q);
            ps.subs.clear();
            return true;
        });
    }

    public static <A> boolean isShutdown(PubSub<A> ps) {
        return ps.shutdown;
    }
}
