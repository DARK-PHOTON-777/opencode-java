package effect4j;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/// A set of finalizers run (in reverse order of registration) when the scope closes.
@SuppressWarnings({"unchecked", "rawtypes"})
public class Scope {

    /// The service key under which the current scope is provided.
    public static final Context.Service<Scope> TAG = Context.Service.of("effect/Scope", Scope.class);

    private record Entry(Function<Exit<?, ?>, Effect<?, ?>> fn, Context ctx) {}

    private final Object lock = new Object();
    private final List<Entry> finalizers = new ArrayList<>();
    private boolean closed;
    private Exit<?, ?> closedWith;
    private final Scope parent;
    private Entry parentEntry;

    private void setParentEntry(Entry e) {
        this.parentEntry = e;
    }

    private Scope(Scope parent) {
        this.parent = parent;
    }

    /// A scope that can be closed.
    public static final class Closeable extends Scope {
        private Closeable(Scope parent) {
            super(parent);
        }
    }

    // ---- construction ----

    public static Closeable makeUnsafe() {
        return new Closeable(null);
    }

    public static <E> Effect<Closeable, E> make() {
        return ctx -> Exit.succeed(makeUnsafe());
    }

    /// A child scope, closed together with this one (or earlier on its own).
    public Closeable forkUnsafe() {
        Closeable child = new Closeable(this);
        Entry e = new Entry(exit -> child.closeWith(exit), Eff.current());
        ((Scope) child).setParentEntry(e);
        addEntry(e);
        return child;
    }

    public <E> Effect<Closeable, E> fork() {
        return ctx -> Exit.succeed(forkUnsafe());
    }

    public static <E> Effect<Closeable, E> fork(Scope s) {
        return s.fork();
    }

    // ---- finalizers ----

    private void addEntry(Entry e) {
        Exit<?, ?> already;
        synchronized (lock) {
            if (!closed) {
                finalizers.add(e);
                return;
            }
            already = closedWith;
        }
        // Closed: run immediately.
        runEntry(e, already);
    }

    /// Registers `fn(exit)` to run when the scope closes.
    public <E> Effect<Void, E> addFinalizer(Function<Exit<?, ?>, Effect<?, ?>> fn) {
        return ctx -> {
            addEntry(new Entry(fn, ctx));
            return Exit.succeed(null);
        };
    }

    public <E> Effect<Void, E> addFinalizerEffect(Effect<?, ?> finalizer) {
        return addFinalizer(x -> finalizer);
    }

    public static <E> Effect<Void, E> addFinalizer(Scope s, Function<Exit<?, ?>, Effect<?, ?>> fn) {
        return s.addFinalizer(fn);
    }

    public void addFinalizerUnsafe(Function<Exit<?, ?>, Effect<?, ?>> fn) {
        addEntry(new Entry(fn, Eff.current()));
    }

    private static Exit<?, ?> runEntry(Entry e, Exit<?, ?> exit) {
        return Fiber.uninterruptibly(() -> {
            try {
                // Closing fiber's services win over those captured at registration (Effect v4 semantics).
                return Eff.run(e.fn().apply(exit), e.ctx().merge(Eff.current()));
            } catch (Throwable t) {
                return Exit.die(Eff.defect(t));
            }
        });
    }

    // ---- closing ----

    /// Blocking close; runs all finalizers (newest first) uninterruptibly. Idempotent.
    @SuppressWarnings({"unchecked", "rawtypes"})
    Exit<Void, Object> close(Exit<?, ?> exit) {
        List<Entry> toRun;
        synchronized (lock) {
            if (closed) return Exit.succeed(null);
            closed = true;
            closedWith = exit;
            toRun = new ArrayList<>(finalizers);
            finalizers.clear();
        }
        if (parent != null && parentEntry != null) {
            synchronized (parent.lock) {
                parent.finalizers.remove(parentEntry);
            }
        }
        Cause<Object> acc = Cause.empty();
        for (int i = toRun.size() - 1; i >= 0; i--) {
            Exit<?, ?> r = runEntry(toRun.get(i), exit);
            if (!(r instanceof Exit.Success)) acc = Cause.combine(acc, (Cause) r.cause());
        }
        return acc.isEmpty() ? Exit.succeed(null) : Exit.failCause(acc);
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    /// `Scope.close(scope, exit)`
    public static <E> Effect<Void, E> close(Closeable scope, Exit<?, ?> exit) {
        return ctx -> (Exit<Void, E>) (Exit) scope.close(exit);
    }

    public <E> Effect<Void, E> closeWith(Exit<?, ?> exit) {
        return ctx -> (Exit<Void, E>) (Exit) close(exit);
    }

    // ---- providing ----

    /// Runs `eff` with `scope` as the ambient Scope service.
    public static <A, E> Effect<A, E> provide(Scope scope, Effect<A, E> eff) {
        return Effect.provideService(eff, TAG, scope);
    }

    /// Runs `eff`, then closes `scope` with its exit.
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <A, E> Effect<A, E> use(Effect<A, E> eff, Closeable scope) {
        return ctx -> {
            Context c = ctx.add(TAG, scope);
            Exit<A, E> ex = Eff.run(eff, c);
            Exit<Void, Object> cl = scope.close(ex);
            if (ex instanceof Exit.Success && !(cl instanceof Exit.Success)) return (Exit) cl;
            if (!(ex instanceof Exit.Success) && !(cl instanceof Exit.Success)) {
                return Exit.failCause(Cause.combine((Cause) ex.cause(), (Cause) cl.cause()));
            }
            return ex;
        };
    }

    public <A, E> Effect<A, E> use(Effect<A, E> eff) {
        return use(eff, (Closeable) this);
    }

    /// The ambient scope.
    public static <E> Effect<Scope, E> current() {
        return TAG.asEffect();
    }

    @Override
    public String toString() {
        return "Scope(" + (isClosed() ? "closed" : "open") + ")";
    }
}
