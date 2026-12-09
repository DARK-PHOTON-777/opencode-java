package effect4j.test;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/// Effect test runner: the Java counterpart of opencode's `it.live` / `it.effect` / `testEffect(layer).live`.
/// A JUnit `@Test @DisplayName("name")` method body is the `it.live(name, ...)` body:
/// <pre>{@code
///   @Test void x() { T.live(() -> { var v = Eff.await(svc.get()); expect(v).toBe(1); return null; }); }
/// }</pre>
public final class T {
    private T() {}

    /// A typed (E channel) failure surfaced to the test as an assertion-style error.
    public static final class EffectFailure extends AssertionError {
        private final transient Object error;

        public EffectFailure(Object error) {
            super("Effect failed: " + describe(error), error instanceof Throwable t ? t : null);
            this.error = error;
        }

        public Object error() {
            return error;
        }

        private static String describe(Object e) {
            if (e instanceof Throwable t) return t.getClass().getSimpleName() + ": " + t.getMessage();
            return Pretty.fmt(e);
        }
    }

    // ------------------------------------------------------------------ cleanup scope (it.live's Scope)

    private static final ThreadLocal<Deque<Runnable>> SCOPE = new ThreadLocal<>();

    /// Registers a finalizer run (LIFO) when the surrounding `T.live` body ends; if none is active it runs at JVM exit.
    public static void onCleanup(Runnable r) {
        Deque<Runnable> s = SCOPE.get();
        if (s != null) s.push(r);
        else Runtime.getRuntime().addShutdownHook(new Thread(r));
    }

    /// `it.live(name, () => Effect.gen(...))` with a direct-style body (use `Eff.await` for `yield*`).
    public static <A> A live(Eff.Body<A> body) {
        return scoped(() -> run(Eff.<A, Object>fn(body)));
    }

    /// `it.effect(...)`: same as live (no TestClock auto-install; use {@link FakeClock}).
    public static <A> A effect(Eff.Body<A> body) {
        return live(body);
    }

    /// Runs an already-built effect inside a cleanup scope.
    public static <A, E> A live(Effect<A, E> eff) {
        return scoped(() -> run(eff));
    }

    /// Runs `body` with a fresh finalizer scope (Tmp.dir() & co. register here).
    public static <A> A scoped(Eff.Body<A> body) {
        Deque<Runnable> prev = SCOPE.get();
        Deque<Runnable> mine = new ArrayDeque<>();
        SCOPE.set(mine);
        Throwable err = null;
        try {
            return body.run();
        } catch (Throwable t) {
            err = t;
            throw sneaky(t);
        } finally {
            if (prev != null) SCOPE.set(prev);
            else SCOPE.remove();
            while (!mine.isEmpty()) {
                try {
                    mine.pop().run();
                } catch (Throwable t) {
                    if (err == null) err = t;
                    else err.addSuppressed(t);
                }
            }
            if (err != null && !(err instanceof RuntimeException) && !(err instanceof Error)) {
                // checked body error already thrown sneakily
            }
        }
    }

    // ------------------------------------------------------------------ running

    /// Runs an effect; returns the value, throws {@link EffectFailure} for a typed failure, rethrows defects.
    public static <A, E> A run(Effect<A, E> eff) {
        return run(eff, Context.empty());
    }

    public static <A, E> A run(Effect<A, E> eff, Context services) {
        Exit<A, E> ex = exit(eff, services);
        return switch (ex) {
            case Exit.Success<A, E> s -> s.value();
            case Exit.Failure<A, E> f -> throw new EffectFailure(f.error());
            case Exit.Die<A, E> d -> throw sneaky(d.defect());
        };
    }

    /// `Effect.exit`: never throws for failures/defects.
    public static <A, E> Exit<A, E> exit(Effect<A, E> eff) {
        return exit(eff, Context.empty());
    }

    public static <A, E> Exit<A, E> exit(Effect<A, E> eff, Context services) {
        return Effect.runExit(Effect.provide(eff, services));
    }

    /// The typed failure value of an effect that must fail (throws if it succeeds).
    public static <A, E> E fail(Effect<A, E> eff) {
        Exit<A, E> ex = exit(eff);
        if (ex instanceof Exit.Failure<A, E> f) return f.error();
        if (ex instanceof Exit.Die<A, E> d) throw sneaky(d.defect());
        throw new Expect.ExpectError("expected effect to fail but it succeeded with: " + Pretty.fmt(((Exit.Success<A, E>) ex).value()));
    }

    // ------------------------------------------------------------------ helpers for Expect

    /// Awaits Effect / CompletableFuture / Future; any other value is returned as is.
    static Object await(Object o) throws Throwable {
        if (o instanceof Effect<?, ?> e) return run(e);
        if (o instanceof CompletableFuture<?> f) {
            try {
                return f.join();
            } catch (CompletionException ce) {
                throw ce.getCause() != null ? ce.getCause() : ce;
            }
        }
        if (o instanceof Future<?> f) {
            try {
                return f.get();
            } catch (ExecutionException ee) {
                throw ee.getCause() != null ? ee.getCause() : ee;
            }
        }
        return o;
    }

    /// What a rejection "is" in bun terms: the typed error for effect failures, else the throwable itself.
    static Object errorValue(Throwable t) {
        if (t instanceof EffectFailure f) return f.error();
        if (t instanceof Eff.Failed f) return f.error();
        return t;
    }

    @SuppressWarnings("unchecked")
    static <X extends Throwable> RuntimeException sneaky(Throwable t) throws X {
        throw (X) t;
    }
}
