package opencode.ai.lib;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Layer;
import effect4j.Scope;
import effect4j.test.T;

/**
 * Port of {@code ai/test/lib/effect.ts}: the test runner for Effect bodies.
 *
 * <p>Upstream {@code it.effect} runs with a TestClock and TestConsole; {@code it.live} runs with the console only. The
 * JVM port has no TestClock (see {@code effect4j.test.FakeClock}), so {@link #effect} and {@link #live} both run the body
 * directly through {@code T.live}. {@link #testEffect} runs a body with a layer provided, like upstream
 * {@code testEffect(layer)}; its {@code effect} and {@code live} are the same runner.
 *
 * <p>Usage from a JUnit method: {@code @Test @DisplayName("title") void x() { Effect.effect(() -> {...}); }}. Inside the
 * body, {@code Eff.await(...)} is {@code yield*}.
 */
public final class Effect {
    private Effect() {}

    /** Upstream {@code it.effect(name, body)} body runner (no layer). */
    public static <A> A effect(Eff.Body<A> body) {
        return T.effect(body);
    }

    /** Upstream {@code it.live(name, body)} body runner (no layer). */
    public static <A> A live(Eff.Body<A> body) {
        return T.live(body);
    }

    /** Upstream {@code testEffect(layer)}: a runner whose bodies get {@code layer}'s services. */
    public static Harness testEffect(Layer<?> layer) {
        return new Harness(layer);
    }

    /** The runner {@link #testEffect} returns: {@code effect(body)} and {@code live(body)} both build the layer first. */
    public record Harness(Layer<?> layer) {
        public <A> A effect(Eff.Body<A> body) {
            return runWith(layer, body);
        }

        public <A> A live(Eff.Body<A> body) {
            return runWith(layer, body);
        }
    }

    /** Builds {@code layer} in a fresh scope, then runs {@code body} with its services in context. */
    @SuppressWarnings("unchecked")
    static <A> A runWith(Layer<?> layer, Eff.Body<A> body) {
        return T.live(() -> {
            Context base = Context.make(Scope.TAG, Scope.makeUnsafe());
            Context services = T.run(Layer.build((Layer<Object>) layer), base);
            return T.run(Eff.fn(body), services);
        });
    }
}
