package effect4j;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/// A running effect on its own virtual thread. Interruption is real: it calls Thread.interrupt on the
/// fiber's thread, except inside uninterruptible regions where it is deferred until the region ends.
public final class Fiber<A, E> {

    /// Thrown (and recorded as a Die defect) when a fiber is interrupted.
    public static final class Interrupted extends RuntimeException {
        private final Long fiberId;

        public Interrupted(Long fiberId) {
            super("Fiber interrupted", null, false, false);
            this.fiberId = fiberId;
        }

        public Long fiberId() {
            return fiberId;
        }
    }

    private static final AtomicLong IDS = new AtomicLong(1);
    private static final ThreadLocal<Fiber<?, ?>> CURRENT = new ThreadLocal<>();

    private final long id = IDS.getAndIncrement();
    private final Object lock = new Object();
    private final CompletableFuture<Exit<A, E>> done = new CompletableFuture<>();
    private final List<Fiber<?, ?>> children = new ArrayList<>();
    private Thread thread;
    private boolean requested;
    private int depth; // > 0 means uninterruptible
    private final Fiber<?, ?> parent;

    private Fiber(Fiber<?, ?> parent) {
        this.parent = parent;
    }

    // ------------------------------------------------------------------
    // Starting
    // ------------------------------------------------------------------

    /// Starts `eff` on a new virtual thread. When `supervised`, the current fiber (if any) interrupts
    /// the child when it itself ends.
    static <A, E> Fiber<A, E> start(Effect<A, E> eff, Context ctx, boolean supervised) {
        Fiber<?, ?> cur = CURRENT.get();
        Fiber<A, E> f = new Fiber<>(supervised ? cur : null);
        if (cur != null) {
            synchronized (cur.lock) {
                f.depth = cur.depth > 0 ? 1 : 0; // inherit interruptibility
            }
            if (supervised) {
                synchronized (cur.children) {
                    cur.children.add(f);
                }
            }
        }
        Thread t = Thread.ofVirtual().unstarted(() -> f.run(eff, ctx));
        f.thread = t;
        t.start();
        return f;
    }

    private void run(Effect<A, E> eff, Context ctx) {
        CURRENT.set(this);
        Exit<A, E> ex;
        try {
            if (shouldInterrupt()) {
                ex = Exit.interrupt(id);
            } else {
                ex = Eff.withContext(ctx, () -> Eff.<A, E>capture(() -> eff.runExit(ctx)));
            }
        } catch (Throwable t) {
            ex = Exit.die(Eff.defect(t));
        }
        // Interrupt and wait for supervised children, uninterruptibly.
        enter();
        try {
            List<Fiber<?, ?>> kids;
            synchronized (children) {
                kids = new ArrayList<>(children);
            }
            for (Fiber<?, ?> k : kids) k.requestInterrupt();
            for (Fiber<?, ?> k : kids) k.awaitQuietly();
        } finally {
            CURRENT.remove();
        }
        if (parent != null) {
            synchronized (parent.children) {
                parent.children.remove(this);
            }
        }
        done.complete(ex);
    }

    private void awaitQuietly() {
        boolean intr = false;
        while (true) {
            try {
                done.get();
                break;
            } catch (InterruptedException ie) {
                intr = true;
            } catch (ExecutionException ee) {
                break;
            }
        }
        if (intr) Thread.currentThread().interrupt();
    }

    // ------------------------------------------------------------------
    // Interruption state
    // ------------------------------------------------------------------

    void requestInterrupt() {
        synchronized (lock) {
            requested = true;
            if (depth == 0 && thread != null && !done.isDone()) thread.interrupt();
        }
    }

    private boolean shouldInterrupt() {
        synchronized (lock) {
            return requested && depth == 0;
        }
    }

    /// Enters an uninterruptible region on this fiber (own thread only).
    private void enter() {
        synchronized (lock) {
            depth++;
            if (depth == 1 && requested) Thread.interrupted(); // clear a delivered-but-unobserved interrupt
        }
    }

    private void leave() {
        synchronized (lock) {
            depth--;
            if (depth == 0 && requested && thread != null) thread.interrupt();
        }
    }

    /// Throws Interrupted when the current fiber has a pending, deliverable interrupt.
    public static void checkpoint() {
        Fiber<?, ?> f = CURRENT.get();
        if (f != null && f.shouldInterrupt()) throw new Interrupted(f.id);
    }

    /// Runs body with interruption masked on the current fiber (no-op off-fiber).
    static <T> T uninterruptibly(Eff.Body<T> body) {
        Fiber<?, ?> f = CURRENT.get();
        if (f == null) return runBody(body);
        f.enter();
        try {
            return runBody(body);
        } finally {
            f.leave();
        }
    }

    /// Runs body with interruption re-enabled on the current fiber.
    static <T> T interruptibly(Eff.Body<T> body) {
        Fiber<?, ?> f = CURRENT.get();
        if (f == null) return runBody(body);
        int saved;
        synchronized (f.lock) {
            saved = f.depth;
            f.depth = 0;
            if (f.requested && f.thread != null) f.thread.interrupt();
        }
        try {
            checkpoint();
            return runBody(body);
        } finally {
            synchronized (f.lock) {
                f.depth = saved;
                if (saved > 0 && f.requested) Thread.interrupted();
            }
        }
    }

    private static <T> T runBody(Eff.Body<T> body) {
        try {
            return body.run();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw Eff.unchecked(t);
        }
    }

    static Long currentId() {
        Fiber<?, ?> f = CURRENT.get();
        return f == null ? null : f.id;
    }

    static boolean currentInterruptRequested() {
        Fiber<?, ?> f = CURRENT.get();
        if (f == null) return false;
        synchronized (f.lock) {
            return f.requested;
        }
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    public long id() {
        return id;
    }

    public boolean isDone() {
        return done.isDone();
    }

    /// The exit if already completed, else null.
    public Exit<A, E> pollExit() {
        return done.isDone() ? done.getNow(null) : null;
    }

    /// `Fiber.getCurrent`
    public static Option<Fiber<?, ?>> getCurrent() {
        return Option.fromNullable(CURRENT.get());
    }

    /// Waits for completion, yielding the fiber's Exit as a value.
    public <E2> Effect<Exit<A, E>, E2> await() {
        return ctx -> {
            try {
                return Exit.succeed(done.get());
            } catch (InterruptedException ie) {
                return Exit.die(Eff.defect(ie));
            } catch (ExecutionException ee) {
                return Exit.die(ee.getCause());
            }
        };
    }

    /// Waits and re-raises the fiber's outcome.
    public Effect<A, E> join() {
        return ctx -> {
            try {
                return done.get();
            } catch (InterruptedException ie) {
                return Exit.die(Eff.defect(ie));
            } catch (ExecutionException ee) {
                return Exit.die(ee.getCause());
            }
        };
    }

    /// Requests interruption and waits for the fiber to finish.
    public <E2> Effect<Exit<A, E>, E2> interrupt() {
        return ctx -> {
            requestInterrupt();
            if (CURRENT.get() == this) return Exit.interrupt(id);
            return this.<E2>await().runExit(ctx);
        };
    }

    public static <A, E, E2> Effect<A, E> join(Fiber<A, E> f) {
        return f.join();
    }

    public static <A, E, E2> Effect<Exit<A, E>, E2> await(Fiber<A, E> f) {
        return f.await();
    }

    public static <A, E, E2> Effect<Exit<A, E>, E2> interrupt(Fiber<A, E> f) {
        return f.interrupt();
    }

    public static <A, E, E2> Effect<List<Exit<A, E>>, E2> awaitAll(Iterable<? extends Fiber<A, E>> fibers) {
        return ctx -> {
            List<Exit<A, E>> out = new ArrayList<>();
            for (Fiber<A, E> f : fibers) {
                Exit<Exit<A, E>, E2> r = f.<E2>await().runExit(ctx);
                if (r instanceof Exit.Success<Exit<A, E>, E2> s) out.add(s.value());
                else return Exit.retype(r);
            }
            return Exit.succeed(out);
        };
    }

    /// Requests interruption of every fiber first, then waits for all.
    public static <A, E, E2> Effect<Void, E2> interruptAll(Iterable<? extends Fiber<A, E>> fibers) {
        return ctx -> {
            List<Fiber<A, E>> list = new ArrayList<>();
            for (Iterator<? extends Fiber<A, E>> it = fibers.iterator(); it.hasNext(); ) list.add(it.next());
            for (Fiber<A, E> f : list) f.requestInterrupt();
            for (Fiber<A, E> f : list) {
                if (CURRENT.get() == f) return Exit.interrupt(f.id);
                Exit<Exit<A, E>, E2> r = f.<E2>await().runExit(ctx);
                if (!(r instanceof Exit.Success)) return Exit.retype(r);
            }
            return Exit.succeed(null);
        };
    }

    @Override
    public String toString() {
        return "Fiber#" + id;
    }
}
