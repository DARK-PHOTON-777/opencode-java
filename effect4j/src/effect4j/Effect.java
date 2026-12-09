package effect4j;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/// A lazy description of a computation; running it on the current (virtual) thread yields an Exit.
@FunctionalInterface
public interface Effect<A, E> {

    Exit<A, E> runExit(Context ctx);

    // ------------------------------------------------------------------
    // Constructors
    // ------------------------------------------------------------------

    static <A, E> Effect<A, E> succeed(A a) {
        return ctx -> Exit.succeed(a);
    }

    static <A, E> Effect<A, E> fail(E e) {
        return ctx -> Exit.fail(e);
    }

    static <A, E> Effect<A, E> die(Throwable t) {
        return ctx -> Exit.die(t);
    }

    static <A, E> Effect<A, E> sync(Supplier<A> s) {
        return ctx -> Eff.<A, E>capture(() -> Exit.succeed(s.get()));
    }

    static <A, E> Effect<A, E> suspend(Supplier<Effect<A, E>> s) {
        return ctx -> Eff.<A, E>capture(() -> s.get().runExit(ctx));
    }

    /// Runs a (possibly blocking) supplier; any exception becomes a Die.
    static <A, E> Effect<A, E> promise(Supplier<A> s) {
        return sync(s);
    }

    /// TS `Effect.try`.
    static <A, E> Effect<A, E> tryCatch(Eff.Body<A> thunk, Function<Throwable, E> onError) {
        return ctx -> Eff.<A, E>capture(() -> {
            try {
                return Exit.succeed(thunk.run());
            } catch (Eff.Failed f) {
                throw f;
            } catch (Throwable t) {
                return Exit.fail(onError.apply(t));
            }
        });
    }

    static <A, E> Effect<A, E> tryPromise(Eff.Body<A> thunk, Function<Throwable, E> onError) {
        return tryCatch(thunk, onError);
    }

    static <E> Effect<Void, E> unit() {
        return succeed(null);
    }

    // ------------------------------------------------------------------
    // Combinators
    // ------------------------------------------------------------------

    default <B> Effect<B, E> map(Function<A, B> f) {
        return ctx -> Eff.<B, E>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            if (ex instanceof Exit.Success<A, E> s) return Exit.succeed(f.apply(s.value()));
            return Exit.retype(ex);
        });
    }

    default <B> Effect<B, E> flatMap(Function<A, Effect<B, E>> f) {
        return ctx -> Eff.<B, E>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            if (ex instanceof Exit.Success<A, E> s) return f.apply(s.value()).runExit(ctx);
            return Exit.retype(ex);
        });
    }

    default <B> Effect<B, E> andThen(Effect<B, E> next) {
        return flatMap(a -> next);
    }

    default <B> Effect<B, E> as(B b) {
        return map(a -> b);
    }

    default Effect<Void, E> asVoid() {
        return map(a -> (Void) null);
    }

    default <E2> Effect<A, E2> mapError(Function<E, E2> f) {
        return ctx -> Eff.<A, E2>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            return switch (ex) {
                case Exit.Success<A, E> s -> Exit.succeed(s.value());
                case Exit.Failure<A, E> fl -> Exit.fail(f.apply(fl.error()));
                case Exit.Die<A, E> d -> Exit.die(d.defect());
            };
        });
    }

    /// Folds failure and success into a single success value; defects still propagate.
    default <B, E2> Effect<B, E2> match(Function<E, B> onFailure, Function<A, B> onSuccess) {
        return ctx -> Eff.<B, E2>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            return switch (ex) {
                case Exit.Success<A, E> s -> Exit.succeed(onSuccess.apply(s.value()));
                case Exit.Failure<A, E> fl -> Exit.succeed(onFailure.apply(fl.error()));
                case Exit.Die<A, E> d -> Exit.die(d.defect());
            };
        });
    }

    default <E2> Effect<A, E2> catchAll(Function<E, Effect<A, E2>> handler) {
        return ctx -> Eff.<A, E2>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            return switch (ex) {
                case Exit.Success<A, E> s -> Exit.succeed(s.value());
                case Exit.Failure<A, E> fl -> handler.apply(fl.error()).runExit(ctx);
                case Exit.Die<A, E> d -> Exit.die(d.defect());
            };
        });
    }

    /// Handles only failures whose error is Tagged with a matching tag; others pass through.
    default Effect<A, E> catchTag(String tag, Function<E, Effect<A, E>> handler) {
        return ctx -> Eff.<A, E>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            if (ex instanceof Exit.Failure<A, E> fl
                    && fl.error() instanceof Tagged t
                    && tag.equals(t._tag())) {
                return handler.apply(fl.error()).runExit(ctx);
            }
            return ex;
        });
    }

    default Effect<A, E> catchCause(Function<Cause<E>, Effect<A, E>> handler) {
        return ctx -> Eff.<A, E>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            return switch (ex) {
                case Exit.Success<A, E> s -> ex;
                case Exit.Failure<A, E> fl -> handler.apply(Cause.fail(fl.error())).runExit(ctx);
                case Exit.Die<A, E> d -> handler.apply(Cause.<E>die(d.defect())).runExit(ctx);
            };
        });
    }

    /// Failure becomes a Die.
    default <E2> Effect<A, E2> orDie() {
        return ctx -> Eff.<A, E2>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            return switch (ex) {
                case Exit.Success<A, E> s -> Exit.succeed(s.value());
                case Exit.Failure<A, E> fl -> {
                    Object err = fl.error();
                    yield Exit.die(err instanceof Throwable t ? t : new IllegalStateException(String.valueOf(err)));
                }
                case Exit.Die<A, E> d -> Exit.die(d.defect());
            };
        });
    }

    default <E2> Effect<A, E2> orElseSucceed(A fallback) {
        return this.<E2>catchAll(e -> succeed(fallback));
    }

    /// Discards both success value and typed failure.
    default <E2> Effect<Void, E2> ignore() {
        return ctx -> Eff.<Void, E2>capture(() -> {
            Exit<A, E> ex = this.runExit(ctx);
            if (ex instanceof Exit.Die<A, E> d) return Exit.die(d.defect());
            return Exit.succeed(null);
        });
    }

    /// Always runs `finalizer` afterwards (like try/finally) and propagates the original outcome.
    default Effect<A, E> ensuring(Effect<?, ?> finalizer) {
        return ctx -> {
            Exit<A, E> ex = Eff.<A, E>capture(() -> this.runExit(ctx));
            Exit<?, ?> fx;
            try {
                fx = finalizer.runExit(ctx);
            } catch (Throwable t) {
                fx = Exit.die(t);
            }
            if (!(ex instanceof Exit.Die) && fx instanceof Exit.Die<?, ?> d) {
                return Exit.die(d.defect());
            }
            return ex;
        };
    }

    // ------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------

    static <A, E> Exit<A, E> runExit(Effect<A, E> eff) {
        Context ctx = Context.empty();
        return Eff.withContext(ctx, () -> Eff.<A, E>capture(() -> eff.runExit(ctx)));
    }

    static <A, E> A runSync(Effect<A, E> eff) {
        return runExit(eff).getOrThrow();
    }

    static <A, E> A runPromise(Effect<A, E> eff) {
        return runSync(eff);
    }

    // ------------------------------------------------------------------
    // Context
    // ------------------------------------------------------------------

    static <E> Effect<Context, E> context() {
        return ctx -> Exit.succeed(Eff.current());
    }

    /// Runs `eff` with the current context extended by `extra`.
    static <A, E> Effect<A, E> provide(Effect<A, E> eff, Context extra) {
        return ctx -> {
            Context merged = ctx.merge(extra);
            return Eff.withContext(merged, () -> Eff.<A, E>capture(() -> eff.runExit(merged)));
        };
    }

    // ------------------------------------------------------------------
    // Collections / concurrency
    // ------------------------------------------------------------------

    /// Sequential; the first failure short-circuits.
    static <T, B, E> Effect<List<B>, E> forEach(Iterable<T> items, Function<T, Effect<B, E>> f) {
        return ctx -> Eff.<List<B>, E>capture(() -> {
            List<B> out = new ArrayList<>();
            for (T item : items) {
                Exit<B, E> ex = f.apply(item).runExit(ctx);
                if (ex instanceof Exit.Success<B, E> s) {
                    out.add(s.value());
                } else {
                    return Exit.retype(ex);
                }
            }
            return Exit.succeed(out);
        });
    }

    /// Unbounded concurrency: one virtual thread per item; results in input order.
    static <T, B, E> Effect<List<B>, E> forEachPar(Iterable<T> items, Function<T, Effect<B, E>> f) {
        return ctx -> {
            List<T> list = new ArrayList<>();
            items.forEach(list::add);
            int n = list.size();
            List<Exit<B, E>> results = new ArrayList<>(Collections.nCopies(n, null));
            Thread[] threads = new Thread[n];
            for (int i = 0; i < n; i++) {
                final int idx = i;
                final T item = list.get(i);
                // ScopedValue is not inherited by new threads: re-bind the parent context.
                threads[i] = Thread.ofVirtual().start(() -> {
                    Exit<B, E> r = Eff.withContext(ctx, () -> Eff.<B, E>capture(() -> f.apply(item).runExit(ctx)));
                    results.set(idx, r); // distinct slots; join() orders visibility
                });
            }
            for (Thread t : threads) {
                try {
                    t.join();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return Exit.die(ie);
                }
            }
            List<B> out = new ArrayList<>(n);
            for (Exit<B, E> r : results) {
                if (r instanceof Exit.Success<B, E> s) {
                    out.add(s.value());
                } else {
                    return Exit.retype(r); // first non-success by input order
                }
            }
            return Exit.succeed(out);
        };
    }

    static <T, B, E> Effect<Void, E> forEachDiscard(Iterable<T> items, Function<T, Effect<B, E>> f) {
        return Effect.<T, B, E>forEach(items, f).map(l -> (Void) null);
    }

    static <T, B, E> Effect<Void, E> forEachParDiscard(Iterable<T> items, Function<T, Effect<B, E>> f) {
        return Effect.<T, B, E>forEachPar(items, f).map(l -> (Void) null);
    }

    static <A, E> Effect<List<A>, E> all(List<Effect<A, E>> effects) {
        return forEach(effects, e -> e);
    }

    // ------------------------------------------------------------------
    // Misc
    // ------------------------------------------------------------------

    static <E> Effect<Void, E> sleep(Duration d) {
        return ctx -> {
            try {
                Thread.sleep(d);
                return Exit.succeed(null);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Exit.die(ie);
            }
        };
    }

    static boolean isEffect(Object o) {
        return o instanceof Effect;
    }

    static <E> Effect<Void, E> logDebug(String msg) {
        return log("DEBUG", msg);
    }

    static <E> Effect<Void, E> logWarning(String msg) {
        return log("WARN", msg);
    }

    static <E> Effect<Void, E> logError(String msg) {
        return log("ERROR", msg);
    }

    private static <E> Effect<Void, E> log(String level, String msg) {
        return ctx -> {
            System.err.println("[" + level + "] " + msg);
            return Exit.succeed(null);
        };
    }
}
