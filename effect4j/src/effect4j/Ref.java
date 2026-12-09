package effect4j;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/// Mutable reference with atomic updates.
public final class Ref<A> {
    /// Result of `modify`: value to return and next state.
    public record Pair<B, A>(B first, A second) {}

    private final AtomicReference<A> cell;

    private Ref(A a) {
        cell = new AtomicReference<>(a);
    }

    public static <A> Ref<A> makeUnsafe(A a) {
        return new Ref<>(a);
    }

    public static <A, E> Effect<Ref<A>, E> make(A a) {
        return ctx -> Exit.succeed(new Ref<>(a));
    }

    public static <A> A getUnsafe(Ref<A> r) {
        return r.cell.get();
    }

    public static <A, E> Effect<A, E> get(Ref<A> r) {
        return Effect.sync(r.cell::get);
    }

    public static <A, E> Effect<Void, E> set(Ref<A> r, A a) {
        return Effect.sync(() -> {
            r.cell.set(a);
            return null;
        });
    }

    public static <A, E> Effect<Void, E> update(Ref<A> r, UnaryOperator<A> f) {
        return Effect.sync(() -> {
            r.cell.updateAndGet(f);
            return null;
        });
    }

    public static <A, E> Effect<A, E> getAndUpdate(Ref<A> r, UnaryOperator<A> f) {
        return Effect.sync(() -> r.cell.getAndUpdate(f));
    }

    public static <A, E> Effect<A, E> updateAndGet(Ref<A> r, UnaryOperator<A> f) {
        return Effect.sync(() -> r.cell.updateAndGet(f));
    }

    public static <A, B, E> Effect<B, E> modify(Ref<A> r, Function<A, Pair<B, A>> f) {
        return Effect.sync(() -> {
            while (true) {
                A cur = r.cell.get();
                Pair<B, A> p = f.apply(cur);
                if (r.cell.compareAndSet(cur, p.second())) return p.first();
            }
        });
    }
}
