package effect4j.stream;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/// Fan-in of several upstream Pulls (each pumped by its own virtual thread) and auxiliary tasks into
/// one bounded blocking queue. The last upstream to end enqueues End; the first Fail/Die is forwarded.
/// close() interrupts and joins all workers (each closes its own Pull in a finally).
public final class Pumps<A, E> implements Pull<A, E> {
    private final BlockingQueue<Step<A, E>> q;
    private final List<Thread> threads = new ArrayList<>();
    private final List<Runnable> pending = new ArrayList<>();
    private final AtomicInteger live = new AtomicInteger();
    private boolean started;
    private boolean finished;

    public Pumps(int capacity) {
        this.q = new LinkedBlockingQueue<>(Math.max(1, capacity));
    }

    /// Registers an upstream; must be called before start().
    public Pumps<A, E> attach(Pull<A, E> up) {
        live.incrementAndGet();
        pending.add(() -> {
            try {
                while (true) {
                    Step<A, E> s = up.pull();
                    if (s instanceof Step.Emit) {
                        q.put(s);
                    } else if (s instanceof Step.End) {
                        if (live.decrementAndGet() == 0) q.put(s);
                        return;
                    } else {
                        q.put(s);
                        return;
                    }
                }
            } catch (InterruptedException ie) {
                // closing
            } finally {
                up.close();
            }
        });
        return this;
    }

    /// Registers a side task that may enqueue steps via the given offer function.
    public Pumps<A, E> task(java.util.function.Consumer<BlockingQueue<Step<A, E>>> body) {
        pending.add(() -> body.accept(q));
        return this;
    }

    public Pumps<A, E> start() {
        started = true;
        for (Runnable r : pending) threads.add(Thread.ofVirtual().start(r));
        pending.clear();
        return this;
    }

    private void ensureStarted() {
        if (!started) start();
    }

    @Override
    public Step<A, E> pull() {
        if (finished) return Step.end();
        ensureStarted();
        try {
            Step<A, E> s = q.take();
            if (!(s instanceof Step.Emit)) finished = true;
            return s;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return Step.die(ie);
        }
    }

    /// Like pull() but returns null on timeout.
    public Step<A, E> poll(long timeout, TimeUnit unit) {
        if (finished) return Step.end();
        ensureStarted();
        try {
            Step<A, E> s = q.poll(timeout, unit);
            if (s != null && !(s instanceof Step.Emit)) finished = true;
            return s;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return Step.die(ie);
        }
    }

    @Override
    public void close() {
        finished = true;
        for (Thread t : threads) t.interrupt();
        boolean interrupted = false;
        for (Thread t : threads) {
            while (true) {
                try {
                    t.join();
                    break;
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
        }
        threads.clear();
        if (interrupted) Thread.currentThread().interrupt();
    }
}
