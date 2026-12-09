package opencode.core;

import effect4j.Deferred;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/** Shared helpers of StateTest, StateGroupTest and StateReplayTest (the upstream tests use `it.effect` + `Effect.gen`). */
final class StateTestSupport {
    private StateTestSupport() {}

    /** `yield*`. */
    @SuppressWarnings("unchecked")
    static <A> A aw(Effect<A, ?> e) {
        return Eff.await((Effect<A, Object>) e);
    }

    /** `it.effect(name, () => Effect.gen(...))`: the body runs inside a Scope, like the test layer's. */
    static void itEffect(Eff.Body<Void> body) {
        T.live(Effect.scoped(Eff.<Void, Object>gen(body)));
    }

    static Effect<Void, Object> sync(Runnable r) {
        return Effect.sync(() -> {
            r.run();
            return null;
        });
    }

    static Effect<Void, Object> never() {
        return Eff.<Void, Object>fn(() -> {
            aw(Deferred.<Void, Object, Object>await(Deferred.<Void, Object>makeUnsafe()));
            return null;
        });
    }

    static Effect<Void, Object> succeed(Deferred<Void, Object> d) {
        return Eff.<Void, Object>fn(() -> {
            aw(Deferred.<Void, Object, Object>succeed(d, null));
            return null;
        });
    }

    static Effect<Void, Object> await(Deferred<Void, Object> d) {
        return Deferred.<Void, Object, Object>await(d);
    }

    static <S, E> State.Interface<S, E> create(Supplier<S> initial, Function<S, E> editor) {
        return State.create(initial, editor);
    }

    static <S, E> State.Interface<S, E> create(
            Supplier<S> initial, Function<S, E> editor, Function<S, Effect<Void, ?>> notify) {
        return State.create(initial, editor, notify);
    }

    static <S, E> State.Interface<S, E> create(
            String name, Supplier<S> initial, Function<S, E> editor, Function<S, Effect<Void, ?>> notify) {
        return State.create(new State.Options<>(name, initial, editor, notify));
    }

    /** `{ values: string[] }` */
    static final class Values {
        final List<String> values = new ArrayList<>();
    }

    /** `{ value: number }` */
    static final class Num {
        int value;

        Num() {}

        Num(int value) {
            this.value = value;
        }
    }

    static boolean same(Object a, Object b) {
        return a == b;
    }

    static Exit<?, ?> exit(Effect<?, ?> e) {
        return aw(e.exit());
    }
}
