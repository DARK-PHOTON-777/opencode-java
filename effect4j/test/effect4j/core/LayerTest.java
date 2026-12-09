package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Layer;
import effect4j.Scope;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LayerTest {
    static final Context.Service<String> A = Context.Service.of("layer/A", String.class);
    static final Context.Service<Integer> B = Context.Service.of("layer/B", Integer.class);
    static final Context.Service<Boolean> C = Context.Service.of("layer/C", Boolean.class);

    private final List<String> log = Collections.synchronizedList(new ArrayList<>());


    private Effect<String, String> acquiring(String name) {
        return Effect.<String, String>acquireRelease(
                Effect.sync(() -> {
                    log.add("build " + name);
                    return name;
                }),
                (v, x) -> Effect.sync(() -> log.add("release " + name)));
    }

    @Test
    void buildProvidesService() {
        Effect<Context, String> eff = Effect.scoped(Layer.<String, String>build(Layer.succeed(A, "hello")));
        assertThat(Effect.runSync(eff).get(A)).isEqualTo("hello");
    }

    @Test
    void effectLayerCanUseAmbientServices() {
        Layer<Integer> b = Layer.effect(B, Effect.<String, String>service(A).map(String::length));
        Effect<Integer, String> eff = Effect.provide(Effect.<Integer, String>service(B),
                b.provide(Layer.succeed(A, "four")));
        assertThat(Effect.runSync(eff)).isEqualTo(4);
    }

    @Test
    void provideHidesDependencyOutput() {
        Layer<Integer> b = Layer.effect(B, Effect.<String, String>service(A).map(String::length));
        Layer<Integer> provided = b.provide(Layer.succeed(A, "xx"));
        Context c = Effect.runSync(Effect.scoped(Layer.<Integer, String>build(provided)));
        assertThat(c.has(B)).isTrue();
        assertThat(c.has(A)).isFalse();
    }

    @Test
    void provideMergeExposesBothOutputs() {
        Layer<Integer> b = Layer.effect(B, Effect.<String, String>service(A).map(String::length));
        Layer<Object> both = b.provideMerge(Layer.succeed(A, "xyz"));
        Context c = Effect.runSync(Effect.scoped(Layer.<Object, String>build(both)));
        assertThat(c.get(A)).isEqualTo("xyz");
        assertThat(c.get(B)).isEqualTo(3);
    }

    @Test
    void mergeCombinesIndependentLayers() {
        Layer<Object> m = Layer.succeed(A, "a").merge(Layer.succeed(B, 2));
        Context c = Effect.runSync(Effect.scoped(Layer.<Object, String>build(m)));
        assertThat(c.get(A)).isEqualTo("a");
        assertThat(c.get(B)).isEqualTo(2);
        Context c2 = Effect.runSync(Effect.scoped(Layer.<Object, String>build(Layer.mergeAll(
                Layer.succeed(A, "a"), Layer.succeed(B, 2), Layer.succeed(C, true)))));
        assertThat(c2.get(C)).isTrue();
    }

    @Test
    void sharedDependencyIsBuiltOnce() {
        AtomicInteger builds = new AtomicInteger();
        Layer<String> shared = Layer.effect(A, Effect.sync(() -> {
            builds.incrementAndGet();
            return "shared";
        }));
        Layer<Integer> b = Layer.effect(B, Effect.<String, String>service(A).map(String::length)).provide(shared);
        Layer<Boolean> c = Layer.effect(C, Effect.<String, String>service(A).map(s -> s.isEmpty())).provide(shared);
        Context ctx = Effect.runSync(Effect.scoped(Layer.<Object, String>build(Layer.mergeAll(b, c))));
        assertThat(ctx.get(B)).isEqualTo(6);
        assertThat(builds.get()).isEqualTo(1);
    }

    @Test
    void sameLayerInstanceInMergeBuildsOnce() {
        AtomicInteger builds = new AtomicInteger();
        Layer<String> once = Layer.effect(A, Effect.sync(() -> {
            builds.incrementAndGet();
            return "x";
        }));
        Effect.runSync(Effect.scoped(Layer.<Object, String>build(Layer.mergeAll(once, once))));
        assertThat(builds.get()).isEqualTo(1);
    }

    @Test
    void freshBypassesMemoization() {
        AtomicInteger builds = new AtomicInteger();
        Layer<String> l = Layer.effect(A, Effect.sync(() -> {
            builds.incrementAndGet();
            return "x";
        }));
        Effect.runSync(Effect.scoped(Layer.<Object, String>build(Layer.mergeAll(l, l.fresh()))));
        assertThat(builds.get()).isEqualTo(2);
    }

    @Test
    void separateBuildsRebuild() {
        AtomicInteger builds = new AtomicInteger();
        Layer<String> l = Layer.effect(A, Effect.sync(() -> {
            builds.incrementAndGet();
            return "x";
        }));
        Effect.runSync(Effect.scoped(Layer.<String, String>build(l)));
        Effect.runSync(Effect.scoped(Layer.<String, String>build(l)));
        assertThat(builds.get()).isEqualTo(2);
    }

    @Test
    void resourcesReleasedWhenBuildScopeCloses() {
        Layer<String> l = Layer.effect(A, acquiring("db"));
        Effect.runSync(Effect.scoped(Eff.fn(() -> {
            Eff.await(Layer.<String, String>build(l));
            log.add("using");
            return null;
        })));
        assertThat(log).containsExactly("build db", "using", "release db");
    }

    @Test
    void layersReleasedInReverseBuildOrder() {
        Layer<String> first = Layer.effect(A, acquiring("first"));
        Layer<Integer> second = Layer.effect(B, Effect.<String, String>service(A).flatMap(a ->
                Effect.<Integer, String>acquireRelease(
                        Effect.sync(() -> {
                            log.add("build second");
                            return 1;
                        }),
                        (v, x) -> Effect.sync(() -> log.add("release second")))));
        Layer<Object> all = second.provideMerge(first);
        Effect.runSync(Effect.scoped(Layer.<Object, String>build(all)));
        assertThat(log).containsExactly("build first", "build second", "release second", "release first");
    }

    @Test
    void effectProvideReleasesAfterUse() {
        Layer<String> l = Layer.effect(A, acquiring("conn"));
        Effect<String, String> eff = Effect.provide(
                Effect.<String, String>service(A).tap(s -> Effect.sync(() -> log.add("use " + s))), l);
        assertThat(Effect.runSync(eff)).isEqualTo("conn");
        assertThat(log).containsExactly("build conn", "use conn", "release conn");
    }

    @Test
    void effectProvideReleasesWhenBodyFails() {
        Layer<String> l = Layer.effect(A, acquiring("conn"));
        Effect<String, String> eff = Effect.provide(Effect.<String, String>fail("oops"), l);
        assertThat(Effect.runExit(eff)).isEqualTo(Exit.fail("oops"));
        assertThat(log).containsExactly("build conn", "release conn");
    }

    @Test
    void buildFailurePropagatesAndSkipsBody() {
        Layer<String> bad = Layer.effect(A, Effect.<String, String>fail("cannot build"));
        AtomicInteger ran = new AtomicInteger();
        Effect<Integer, String> eff = Effect.provide(Effect.sync(() -> ran.incrementAndGet()), bad);
        Exit<Integer, String> ex = Effect.runExit(eff);
        assertThat(ex).isEqualTo(Exit.fail("cannot build"));
        assertThat(ran.get()).isZero();
    }

    @Test
    void failedLayerStillReleasesEarlierLayers() {
        Layer<String> good = Layer.effect(A, acquiring("good"));
        Layer<Integer> bad = Layer.effect(B, Effect.<String, String>service(A).flatMap(x -> Effect.<Integer, String>fail("bad layer")));
        Layer<Object> all = bad.provideMerge(good);
        Exit<Context, String> ex = Effect.runExit(Effect.scoped(Layer.<Object, String>build(all)));
        assertThat(ex.isSuccess()).isFalse();
        assertThat(log).containsExactly("build good", "release good");
    }

    @Test
    void syncAndSucceedContextLayers() {
        Layer<Object> l = Layer.succeedContext(Context.make(A, "ctx").add(B, 5));
        Context c = Effect.runSync(Effect.scoped(Layer.<Object, String>build(l)));
        assertThat(c.get(A)).isEqualTo("ctx");
        assertThat(c.get(B)).isEqualTo(5);
        assertThat(Effect.runSync(Effect.scoped(Layer.<String, String>build(Layer.sync(A, () -> "s")))).get(A)).isEqualTo("s");
    }

    @Test
    void scopeIsAvailableWhileBuildingForFinalizers() {
        Layer<Object> l = Layer.effectDiscard(Effect.<String>addFinalizer(x -> Effect.sync(() -> log.add("layer-fin"))));
        Effect.runSync(Effect.scoped(Layer.<Object, String>build(l)));
        assertThat(log).containsExactly("layer-fin");
    }
}
