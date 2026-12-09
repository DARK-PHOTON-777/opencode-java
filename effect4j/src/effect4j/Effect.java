package effect4j;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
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

    /// `Effect.void`
    static <E> Effect<Void, E> void_() {
        return succeed(null);
    }

    /// `Effect.fn("name")(body)`; `Effect.fn("name", body)` is the direct form.
    static <A, E> Effect<A, E> fn(String name, Eff.Body<A> body) {
        return Eff.fn(name, body);
    }

    static <A, E> Effect<A, E> fn(Eff.Body<A> body) {
        return Eff.fn(body);
    }

    static <A, E> Effect<A, E> fnUntraced(Eff.Body<A> body) {
        return Eff.fnUntraced(body);
    }

    static <A, E> Effect<A, E> gen(Eff.Body<A> body) {
        return Eff.gen(body);
    }

    static <A, E> Effect<A, E> failCause(Cause<E> cause) {
        return ctx -> Exit.failCause(cause);
    }

    /// Interrupts the running fiber.
    static <A, E> Effect<A, E> interrupt() {
        return ctx -> Exit.interrupt(Fiber.currentId());
    }

    static <A, E> Effect<A, E> uninterruptible(Effect<A, E> eff) {
        return eff.uninterruptible();
    }

    static <A, E> Effect<A, E> interruptible(Effect<A, E> eff) {
        return eff.interruptible();
    }

    static <A, E> Effect<A, E> onExit(Effect<A, E> eff, Function<Exit<A, E>, Effect<?, ?>> f) {
        return eff.onExit(f);
    }

    // ------------------------------------------------------------------
    // Services
    // ------------------------------------------------------------------

    static <S, E> Effect<S, E> service(Context.Tag<S> tag) {
        return tag.asEffect();
    }

    static <S, E> Effect<Option<S>, E> serviceOption(Context.Tag<S> tag) {
        return ctx -> Exit.succeed(ctx.getOptional(tag));
    }

    static <A, E, S> Effect<A, E> provideService(Effect<A, E> eff, Context.Tag<S> tag, S service) {
        return provide(eff, Context.make(tag, service));
    }

    static <A, E> Effect<A, E> provide(Effect<A, E> eff, Layer<?> layer) {
        return Layer.provideTo(eff, layer);
    }

    // ------------------------------------------------------------------
    // Scopes and fibers
    // ------------------------------------------------------------------

    /// Runs `eff` with a fresh Scope that is closed (finalizers newest-first) when it completes.
    static <A, E> Effect<A, E> scoped(Effect<A, E> eff) {
        return ctx -> Scope.<A, E>use(eff, Scope.makeUnsafe()).runExit(ctx);
    }

    static <E> Effect<Void, E> addFinalizer(Function<Exit<?, ?>, Effect<?, ?>> fn) {
        return ctx -> ctx.getOptional(Scope.TAG) instanceof Option.Some<Scope> s
                ? s.value().<E>addFinalizer(fn).runExit(ctx)
                : Exit.die(new IllegalStateException("No Scope in context"));
    }

    /// Acquires uninterruptibly and registers `release(a, exit)` on the ambient Scope.
    static <A, E> Effect<A, E> acquireRelease(Effect<A, E> acquire, java.util.function.BiFunction<A, Exit<?, ?>, Effect<?, ?>> release) {
        return ctx -> Fiber.uninterruptibly(() -> {
            Exit<A, E> ex = Eff.run(acquire, ctx);
            if (!(ex instanceof Exit.Success<A, E> ok)) return ex;
            Exit<Void, Object> r = Effect.<Object>addFinalizer(x -> release.apply(ok.value(), x)).runExit(ctx);
            return r instanceof Exit.Success ? ex : (Exit<A, E>) (Exit) r;
        });
    }

    static <A, E, B> Effect<B, E> acquireUseRelease(Effect<A, E> acquire, Function<A, Effect<B, E>> use,
            java.util.function.BiFunction<A, Exit<B, E>, Effect<?, ?>> release) {
        return ctx -> {
            Exit<A, E> ex = Fiber.uninterruptibly(() -> Eff.run(acquire, ctx));
            if (!(ex instanceof Exit.Success<A, E> ok)) return Exit.retype(ex);
            return use.apply(ok.value()).onExit(x -> release.apply(ok.value(), x)).runExit(ctx);
        };
    }

    /// Forks a fiber supervised by the current fiber (interrupted when the parent ends).
    static <A, E, E2> Effect<Fiber<A, E>, E2> fork(Effect<A, E> eff) {
        return ctx -> Exit.succeed(Fiber.start(eff, ctx, true));
    }

    /// Forks an unsupervised fiber.
    static <A, E, E2> Effect<Fiber<A, E>, E2> forkDaemon(Effect<A, E> eff) {
        return ctx -> Exit.succeed(Fiber.start(eff, ctx, false));
    }

    /// Forks a fiber interrupted when `scope` closes.
    static <A, E, E2> Effect<Fiber<A, E>, E2> forkIn(Effect<A, E> eff, Scope scope) {
        return ctx -> {
            Fiber<A, E> f = Fiber.start(eff, ctx, false);
            scope.addFinalizerUnsafe(x -> f.<Object>interrupt());
            return Exit.succeed(f);
        };
    }

    /// Forks a fiber tied to the ambient Scope.
    static <A, E, E2> Effect<Fiber<A, E>, E2> forkScoped(Effect<A, E> eff) {
        return ctx -> {
            Scope sc = ctx.getOption(Scope.TAG);
            if (sc == null) return Exit.die(new IllegalStateException("No Scope in context"));
            return Effect.<A, E, E2>forkIn(eff, sc).runExit(ctx);
        };
    }

    // ------------------------------------------------------------------
    // Combinators
    // ------------------------------------------------------------------

    default <B> Effect<B, E> map(Function<A, B> f) {
        return ctx -> Eff.<B, E>capture(() -> {
            Fiber.checkpoint();
            Exit<A, E> ex = this.runExit(ctx);
            if (ex instanceof Exit.Success<A, E> s) return Exit.succeed(f.apply(s.value()));
            return Exit.retype(ex);
        });
    }

    default <B> Effect<B, E> flatMap(Function<A, Effect<B, E>> f) {
        return ctx -> Eff.<B, E>capture(() -> {
            Fiber.checkpoint();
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
            if (ex instanceof Exit.Success) return ex;
            return handler.apply(ex.cause()).runExit(ctx);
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

    /// Always runs `finalizer` afterwards (like try/finally, uninterruptibly) and propagates the original outcome.
    default Effect<A, E> ensuring(Effect<?, ?> finalizer) {
        return onExit(x -> finalizer);
    }

    /// Runs `f(exit)` uninterruptibly after this effect, whatever its outcome.
    @SuppressWarnings({"unchecked", "rawtypes"})
    default Effect<A, E> onExit(Function<Exit<A, E>, Effect<?, ?>> f) {
        return ctx -> {
            Exit<A, E> ex = Eff.<A, E>run(this, ctx);
            Exit<?, ?> fx = Fiber.uninterruptibly(() -> {
                try {
                    return Eff.run((Effect) f.apply(ex), ctx);
                } catch (Throwable t) {
                    return Exit.die(Eff.defect(t));
                }
            });
            if (fx instanceof Exit.Success) return ex;
            if (ex instanceof Exit.Success) return (Exit) fx;
            return Exit.failCause(Cause.combine(ex.cause(), (Cause) fx.cause()));
        };
    }

    default <B> Effect<A, E> tap(Function<A, Effect<B, E>> f) {
        return flatMap(a -> f.apply(a).map(b -> a));
    }

    /// Reifies the outcome as a value.
    default <E2> Effect<Exit<A, E>, E2> exit() {
        return ctx -> Exit.succeed(Eff.<A, E>run(this, ctx));
    }

    default Effect<A, E> uninterruptible() {
        return ctx -> Fiber.uninterruptibly(() -> this.runExit(ctx));
    }

    default Effect<A, E> interruptible() {
        return ctx -> Fiber.interruptibly(() -> this.runExit(ctx));
    }

    default <S> Effect<A, E> provideService(Context.Tag<S> tag, S service) {
        return provideService(this, tag, service);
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
                Fiber.checkpoint();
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

    /// `{concurrency, discard}` options for forEach.
    record ForEachOptions(Integer concurrency, boolean discard) {
        /// A positive bound, or "unbounded" via {@link #unbounded()}.
        public static ForEachOptions concurrency(int n) {
            return new ForEachOptions(n, false);
        }

        public static ForEachOptions unbounded() {
            return new ForEachOptions(-1, false);
        }

        public static ForEachOptions sequential() {
            return new ForEachOptions(null, false);
        }

        public ForEachOptions withDiscard() {
            return new ForEachOptions(concurrency, true);
        }
    }

    static <T, B, E> Effect<List<B>, E> forEach(Iterable<T> items, Function<T, Effect<B, E>> f, ForEachOptions opts) {
        Effect<List<B>, E> run;
        if (opts.concurrency() == null || opts.concurrency() == 1) {
            run = forEach(items, f);
        } else {
            run = ctx -> {
                List<T> list = new ArrayList<>();
                items.forEach(list::add);
                return runConcurrent(list, f, opts.concurrency(), ctx);
            };
        }
        return opts.discard() ? run.map(l -> List.<B>of()) : run;
    }

    private static <T, B, E> Exit<List<B>, E> runConcurrent(List<T> items, Function<T, Effect<B, E>> f, int limit, Context ctx) {
        int n = items.size();
        Semaphore sem = limit > 0 ? new Semaphore(limit) : null;
        List<Fiber<B, E>> fibers = new java.util.concurrent.CopyOnWriteArrayList<>();
        AtomicReference<Exit<B, E>> first = new AtomicReference<>();
        for (int i = 0; i < n; i++) {
            T item = items.get(i);
            Effect<B, E> task = c -> {
                try {
                    if (sem != null) sem.acquire();
                } catch (InterruptedException ie) {
                    return Exit.die(Eff.defect(ie));
                }
                Exit<B, E> r;
                try {
                    Fiber.checkpoint();
                    r = Eff.run(f.apply(item), c);
                } catch (Throwable t) {
                    r = Exit.die(Eff.defect(t));
                } finally {
                    if (sem != null) sem.release();
                }
                if (!(r instanceof Exit.Success)) {
                    first.compareAndSet(null, r);
                    for (Fiber<B, E> o : fibers) o.requestInterrupt();
                }
                return r;
            };
            fibers.add(Fiber.start(task, ctx, true));
            if (first.get() != null) break;
        }
        if (first.get() != null) for (Fiber<B, E> o : fibers) o.requestInterrupt();
        List<B> out = new ArrayList<>(n);
        for (Fiber<B, E> fb : fibers) {
            Exit<Exit<B, E>, Object> r = fb.<Object>await().runExit(ctx);
            if (!(r instanceof Exit.Success<Exit<B, E>, Object> ok)) {
                // The waiter itself was interrupted: cancel the children.
                for (Fiber<B, E> o : fibers) o.requestInterrupt();
                return (Exit) r;
            }
            if (ok.value() instanceof Exit.Success<B, E> v) out.add(v.value());
        }
        Exit<B, E> failed = first.get();
        if (failed != null) return Exit.retype(failed);
        return Exit.succeed(out);
    }

    static <T, B, E> Effect<Void, E> forEachDiscard(Iterable<T> items, Function<T, Effect<B, E>> f, ForEachOptions opts) {
        return forEach(items, f, opts).map(l -> (Void) null);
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
                Fiber.checkpoint();
                Thread.sleep(d);
                return Exit.succeed(null);
            } catch (InterruptedException ie) {
                Throwable t = Eff.defect(ie);
                if (!(t instanceof Fiber.Interrupted)) Thread.currentThread().interrupt();
                return Exit.die(t);
            } catch (Fiber.Interrupted i) {
                return Exit.die(i);
            }
        };
    }

    static boolean isEffect(Object o) {
        return o instanceof Effect;
    }

    static <E> Effect<Void, E> logInfo(String msg) {
        return log("INFO", msg);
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
