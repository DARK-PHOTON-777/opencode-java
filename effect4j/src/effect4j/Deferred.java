package effect4j;

import java.util.concurrent.CompletableFuture;

/// A single-assignment variable; `await` blocks the (virtual) thread until completed.
public final class Deferred<A, E> {
    private final CompletableFuture<Exit<A, E>> future = new CompletableFuture<>();

    private Deferred() {}

    public static <A, E> Deferred<A, E> makeUnsafe() {
        return new Deferred<>();
    }

    public static <A, E, X> Effect<Deferred<A, E>, X> make() {
        return ctx -> Exit.succeed(new Deferred<>());
    }

    public static <A, E, X> Effect<A, E> await(Deferred<A, E> d) {
        return ctx -> {
            try {
                return d.future.get();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Exit.die(ie);
            } catch (Exception e) {
                return Exit.die(e);
            }
        };
    }

    /// True if this call completed the deferred.
    public static <A, E> boolean doneUnsafe(Deferred<A, E> d, Exit<A, E> exit) {
        return d.future.complete(exit);
    }

    public static <A, E, X> Effect<Boolean, X> done(Deferred<A, E> d, Exit<A, E> exit) {
        return Effect.sync(() -> doneUnsafe(d, exit));
    }

    public static <A, E, X> Effect<Boolean, X> succeed(Deferred<A, E> d, A a) {
        return done(d, Exit.succeed(a));
    }

    public static <A, E, X> Effect<Boolean, X> fail(Deferred<A, E> d, E e) {
        return done(d, Exit.fail(e));
    }

    public static <A, E, X> Effect<Boolean, X> die(Deferred<A, E> d, Throwable t) {
        return done(d, Exit.die(t));
    }

    /// Completes with an interruption defect (CancellationException).
    public static <A, E, X> Effect<Boolean, X> interrupt(Deferred<A, E> d) {
        return done(d, Exit.interrupt());
    }

    public static <A, E> boolean isDoneUnsafe(Deferred<A, E> d) {
        return d.future.isDone();
    }

    public static <A, E, X> Effect<Boolean, X> isDone(Deferred<A, E> d) {
        return Effect.sync(() -> isDoneUnsafe(d));
    }

    /// Non-blocking peek.
    public static <A, E> Option<Exit<A, E>> pollUnsafe(Deferred<A, E> d) {
        return d.future.isDone() ? Option.some(d.future.join()) : Option.none();
    }
}
