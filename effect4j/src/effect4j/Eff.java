package effect4j;

/// Direct-style entry points: `Eff.await(e)` is the Java spelling of `yield* e`.
public final class Eff {
    private Eff() {}

    /// The running fiber's context. A ThreadLocal is per-(virtual-)thread, and is NOT
    /// inherited by a freshly started thread, so forking code (e.g. forEachPar) must
    /// re-bind the parent context on each child via withContext. We use ThreadLocal
    /// rather than ScopedValue so no `--enable-preview` is needed on JDK 21.
    public static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    @FunctionalInterface
    public interface Body<A> {
        A run() throws Throwable;
    }

    /// Unchecked carrier for a typed failure thrown out of a direct-style body.
    public static final class Failed extends RuntimeException {
        private final transient Object error;

        public Failed(Object error) {
            super(null, null, false, false); // no stack trace: used for control flow
            this.error = error;
        }

        public Object error() {
            return error;
        }
    }

    /// Current fiber context, or empty when nothing is bound.
    public static Context current() {
        Context c = CURRENT.get();
        return c != null ? c : Context.empty();
    }

    public static <A, E> A await(Effect<A, E> eff) {
        Exit<A, E> ex = eff.runExit(current());
        return switch (ex) {
            case Exit.Success<A, E> s -> s.value();
            case Exit.Failure<A, E> f -> throw new Failed(f.error());
            case Exit.Die<A, E> d -> throw unchecked(d.defect());
        };
    }

    public static <A, E> Effect<A, E> fn(String name, Body<A> body) {
        return new Fn<>(name, body);
    }

    public static <A, E> Effect<A, E> fn(Body<A> body) {
        return new Fn<>("anonymous", body);
    }

    public static <A, E> Effect<A, E> gen(String name, Body<A> body) {
        return fn(name, body);
    }

    public static <A, E> Effect<A, E> gen(Body<A> body) {
        return fn(body);
    }

    public static <A, E> Effect<A, E> fnUntraced(Body<A> body) {
        return fn(body);
    }

    private record Fn<A, E>(String name, Body<A> body) implements Effect<A, E> {
        @Override
        @SuppressWarnings("unchecked") // E is erased; Failed carries whatever was failed with
        public Exit<A, E> runExit(Context ctx) {
            try {
                Fiber.checkpoint();
                return Exit.succeed(withContext(ctx, body));
            } catch (Failed f) {
                return Exit.fail((E) f.error());
            } catch (Throwable t) {
                return Exit.die(defect(t));
            }
        }

        @Override
        public String toString() {
            return "Effect(" + name + ")";
        }
    }

    /// Runs `body` with CURRENT bound to `ctx`, restoring the previous binding
    /// afterward (so nested binds behave). Exceptions propagate unchanged, with
    /// checked exceptions sneakily rethrown for Fn to turn into a Die.
    public static <A> A withContext(Context ctx, Body<A> body) {
        Context previous = CURRENT.get();
        CURRENT.set(ctx);
        try {
            return body.run();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw Eff.<RuntimeException>sneaky(t); // preserve checked exceptions for Fn to turn into Die
        } finally {
            if (previous != null) CURRENT.set(previous);
            else CURRENT.remove();
        }
    }

    /// Runs `body`, mapping thrown Failed to Failure and any other throwable to Die.
    @SuppressWarnings("unchecked")
    static <A, E> Exit<A, E> capture(Body<Exit<A, E>> body) {
        try {
            return body.run();
        } catch (Failed f) {
            return Exit.fail((E) f.error());
        } catch (Throwable t) {
            return Exit.die(defect(t));
        }
    }

    /// Runs `eff` with `ctx` bound as the current context, capturing any throw as an Exit.
    public static <A, E> Exit<A, E> run(Effect<A, E> eff, Context ctx) {
        return withContext(ctx, () -> Eff.<A, E>capture(() -> eff.runExit(ctx)));
    }

    /// Maps a throwable to the defect recorded in a Die: an InterruptedException on an
    /// interrupt-requested fiber becomes Fiber.Interrupted.
    static Throwable defect(Throwable t) {
        if (t instanceof InterruptedException && Fiber.currentInterruptRequested()) {
            return new Fiber.Interrupted(Fiber.currentId());
        }
        return t;
    }

    /// Converts any throwable into something throwable without a `throws` clause.
    static RuntimeException unchecked(Throwable t) {
        if (t instanceof RuntimeException r) return r;
        if (t instanceof Error e) throw e;
        return new RuntimeException(t);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T sneaky(Throwable t) throws T {
        throw (T) t;
    }
}
