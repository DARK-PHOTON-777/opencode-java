package effect4j;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/// A recipe for building services into a Context. Layers are built at most once per {@link MemoMap}
/// and their resources are released with the Scope they are built in.
/// The type parameter is phantom (the "ROut" tag); errors are erased to Object.
@SuppressWarnings({"unchecked", "rawtypes"})
public abstract class Layer<S> {

    /// Core build step: input comes from `ctx`; resources are attached to `scope`.
    @FunctionalInterface
    interface Builder {
        Exit<Context, Object> build(MemoMap memo, Scope.Closeable scope, Context ctx);
    }

    /// Per-build cache so each layer instance is built once.
    public static final class MemoMap {
        private static final class Slot {
            Exit<Context, Object> result;
            Scope.Closeable layerScope;
            int refs;
        }

        private final Map<Layer<?>, Slot> slots = new IdentityHashMap<>();

        public MemoMap() {}

        Exit<Context, Object> getOrBuild(Layer<?> layer, Scope.Closeable scope, Context ctx) {
            Slot slot;
            boolean mine = false;
            synchronized (this) {
                slot = slots.get(layer);
                if (slot == null) {
                    slot = new Slot();
                    slot.layerScope = Scope.makeUnsafe();
                    slots.put(layer, slot);
                    mine = true;
                }
                slot.refs++;
            }
            final Slot s = slot;
            if (mine) {
                Exit<Context, Object> r = layer.builder().build(this, s.layerScope, ctx);
                synchronized (s) {
                    s.result = r;
                    s.notifyAll();
                }
            } else {
                synchronized (s) {
                    while (s.result == null) {
                        try {
                            s.wait();
                        } catch (InterruptedException ie) {
                            synchronized (this) {
                                s.refs--;
                            }
                            return Exit.die(Eff.defect(ie));
                        }
                    }
                }
            }
            // Release the layer's own scope once every requester's scope has closed.
            scope.addFinalizerUnsafe(exit -> c -> {
                boolean last;
                synchronized (this) {
                    last = --s.refs == 0;
                    if (last) slots.remove(layer, s);
                }
                if (!last) return Exit.<Object, Object>succeed(null);
                return (Exit<Object, Object>) (Exit) s.layerScope.<Object>closeWith(exit).runExit(c);
            });
            return s.result;
        }
    }

    abstract Builder builder();

    private static <S> Layer<S> of(Builder b) {
        return new Layer<>() {
            @Override
            Builder builder() {
                return b;
            }
        };
    }

    private Context.Tag<?> single;

    /// The tag of a single-service layer, or null.
    public Context.Tag<S> tag() {
        return (Context.Tag<S>) single;
    }

    // ------------------------------------------------------------------
    // Constructors
    // ------------------------------------------------------------------

    private static Exit<Context, Object> runIn(Effect<?, ?> eff, Scope.Closeable scope, Context ctx,
            Function<Object, Context> toContext) {
        Context c = ctx.add(Scope.TAG, scope);
        Exit<?, ?> ex = Eff.run((Effect) eff, c);
        if (ex instanceof Exit.Success<?, ?> ok) return Exit.succeed(toContext.apply(ok.value()));
        return (Exit) ex;
    }

    public static <S> Layer<S> effect(Context.Tag<S> tag, Effect<S, ?> build) {
        Layer<S> l = of((memo, scope, ctx) -> runIn(build, scope, ctx, v -> Context.make((Context.Tag) tag, v)));
        l.single = tag;
        return l;
    }

    public static <S> Layer<S> succeed(Context.Tag<S> tag, S value) {
        return effect(tag, Effect.succeed(value));
    }

    public static <S> Layer<S> sync(Context.Tag<S> tag, Supplier<S> value) {
        return effect(tag, Effect.sync(value));
    }

    /// Builds a layer from an effect producing a whole Context.
    public static Layer<Object> effectContext(Effect<Context, ?> build) {
        return of((memo, scope, ctx) -> runIn(build, scope, ctx, v -> (Context) v));
    }

    public static Layer<Object> succeedContext(Context c) {
        return effectContext(Effect.succeed(c));
    }

    /// Runs an effect for its side effects; provides nothing.
    public static Layer<Object> effectDiscard(Effect<?, ?> eff) {
        return of((memo, scope, ctx) -> runIn(eff, scope, ctx, v -> Context.empty()));
    }

    public static Layer<Object> empty() {
        return succeedContext(Context.empty());
    }

    public static <S> Layer<S> suspend(Supplier<Layer<S>> f) {
        return of((memo, scope, ctx) -> {
            Layer<S> inner;
            try {
                inner = f.get();
            } catch (Throwable t) {
                return Exit.die(t);
            }
            return memo.getOrBuild(inner, scope, ctx);
        });
    }

    /// An effect that yields a layer, which is then built.
    public static <S> Layer<S> unwrap(Effect<Layer<S>, ?> eff) {
        return of((memo, scope, ctx) -> {
            Exit<?, ?> ex = Eff.run((Effect) eff.map(l -> l), ctx.add(Scope.TAG, scope));
            if (!(ex instanceof Exit.Success<?, ?> ok)) return (Exit) ex;
            return memo.getOrBuild((Layer<?>) ok.value(), scope, ctx);
        });
    }

    // ------------------------------------------------------------------
    // Combinators
    // ------------------------------------------------------------------

    /// Feeds `dependency`'s output into this layer's input; outputs only this layer's services.
    public Layer<S> provide(Layer<?> dependency) {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> {
            Exit<Context, Object> dep = memo.getOrBuild(dependency, scope, ctx);
            if (!(dep instanceof Exit.Success<Context, Object> d)) return dep;
            return memo.getOrBuild(self, scope, ctx.merge(d.value()));
        });
    }

    /// Like provide, but the output contains both layers' services.
    public Layer<Object> provideMerge(Layer<?> dependency) {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> {
            Exit<Context, Object> dep = memo.getOrBuild(dependency, scope, ctx);
            if (!(dep instanceof Exit.Success<Context, Object> d)) return dep;
            Exit<Context, Object> mine = memo.getOrBuild(self, scope, ctx.merge(d.value()));
            if (!(mine instanceof Exit.Success<Context, Object> m)) return mine;
            return Exit.succeed(d.value().merge(m.value()));
        });
    }

    public Layer<Object> merge(Layer<?> other) {
        return mergeAll(this, other);
    }

    public static Layer<Object> merge(Layer<?> a, Layer<?> b) {
        return mergeAll(a, b);
    }

    /// Builds all layers against the same input and merges their outputs (later wins).
    public static Layer<Object> mergeAll(Layer<?>... layers) {
        return of((memo, scope, ctx) -> {
            Context out = Context.empty();
            for (Layer<?> l : layers) {
                Exit<Context, Object> r = memo.getOrBuild(l, scope, ctx);
                if (!(r instanceof Exit.Success<Context, Object> ok)) return r;
                out = out.merge(ok.value());
            }
            return Exit.succeed(out);
        });
    }

    /// Typed build failures become defects.
    public Layer<S> orDie() {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> {
            Exit<Context, Object> r = memo.getOrBuild(self, scope, ctx);
            if (r instanceof Exit.Failure<Context, Object> f) {
                return Exit.die(f.error() instanceof Throwable t ? t : new IllegalStateException(String.valueOf(f.error())));
            }
            return r;
        });
    }

    /// Runs `f(output)` after building; its failure fails the layer.
    public Layer<S> tap(Function<Context, Effect<?, ?>> f) {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> {
            Exit<Context, Object> r = memo.getOrBuild(self, scope, ctx);
            if (!(r instanceof Exit.Success<Context, Object> ok)) return r;
            Exit<?, ?> t = Eff.run((Effect) f.apply(ok.value()), ctx.merge(ok.value()).add(Scope.TAG, scope));
            return t instanceof Exit.Success ? r : (Exit) t;
        });
    }

    public Layer<S> catchCause(Function<Cause<Object>, Layer<S>> handler) {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> {
            Exit<Context, Object> r = memo.getOrBuild(self, scope, ctx);
            if (r instanceof Exit.Success) return r;
            return memo.getOrBuild(handler.apply((Cause<Object>) r.cause()), scope, ctx);
        });
    }

    /// Builds this layer fresh (bypassing the shared MemoMap).
    public Layer<S> fresh() {
        Layer<S> self = this;
        return of((memo, scope, ctx) -> self.builder().build(new MemoMap(), scope, ctx));
    }

    // ------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------

    /// Builds into `scope` using a fresh MemoMap; the context comes from the running effect.
    public static <S, E> Effect<Context, E> buildWithScope(Layer<S> layer, Scope.Closeable scope) {
        return buildWithMemoMap(layer, new MemoMap(), scope);
    }

    public static <S, E> Effect<Context, E> buildWithMemoMap(Layer<S> layer, MemoMap memo, Scope.Closeable scope) {
        return ctx -> (Exit) memo.getOrBuild(layer, scope, ctx);
    }

    /// `Layer.build`: builds using the ambient Scope, which owns the resulting resources.
    public static <S, E> Effect<Context, E> build(Layer<S> layer) {
        return ctx -> {
            Scope sc = ctx.getOption(Scope.TAG);
            if (!(sc instanceof Scope.Closeable c)) {
                return Exit.die(new IllegalStateException("Layer.build requires a Closeable Scope in context"));
            }
            return (Exit) new MemoMap().getOrBuild(layer, c, ctx);
        };
    }

    public <E> Effect<Context, E> build() {
        return build(this);
    }

    /// Runs `eff` with the layer's services provided; resources are released when `eff` ends.
    static <A, E> Effect<A, E> provideTo(Effect<A, E> eff, Layer<?> layer) {
        return ctx -> {
            Scope.Closeable scope = Scope.makeUnsafe();
            Exit<A, E> ex;
            Exit<Context, Object> built = new MemoMap().getOrBuild(layer, scope, ctx);
            if (built instanceof Exit.Success<Context, Object> ok) {
                Context c = ctx.merge(ok.value());
                ex = Eff.run(eff, c);
            } else {
                ex = (Exit) built;
            }
            Exit<Void, Object> cl = scope.close(ex);
            if (cl instanceof Exit.Success) return ex;
            if (ex instanceof Exit.Success) return (Exit) cl;
            return Exit.failCause(Cause.combine((Cause) ex.cause(), (Cause) cl.cause()));
        };
    }

    /// Legacy: builds the layer and returns `base` extended with its output. The scope is not closed.
    public Effect<Context, Object> buildInto(Context base) {
        return ctx -> {
            Scope amb = base.getOption(Scope.TAG);
            Scope.Closeable sc = amb instanceof Scope.Closeable c ? c : Scope.makeUnsafe();
            Exit<Context, Object> r = Eff.withContext(base, () -> new MemoMap().getOrBuild(this, sc, base));
            if (r instanceof Exit.Success<Context, Object> ok) return Exit.succeed(base.merge(ok.value()));
            return r;
        };
    }
}
