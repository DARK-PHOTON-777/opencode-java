package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Cause;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Tagged;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class EffectTest {
    record Err(String _tag, String msg) implements Tagged {}

    static final Context.Service<String> NAME = Context.Service.of("effect/Name", String.class);

    @Test
    void mapAndFlatMapCompose() {
        Effect<Integer, String> e = Effect.<Integer, String>succeed(2).map(x -> x + 1).flatMap(x -> Effect.succeed(x * 10));
        assertThat(Effect.runSync(e)).isEqualTo(30);
    }

    @Test
    void failShortCircuitsLaterSteps() {
        AtomicBoolean ran = new AtomicBoolean();
        Effect<Integer, String> e = Effect.<Integer, String>fail("no").flatMap(x -> Effect.sync(() -> {
            ran.set(true);
            return x;
        }));
        assertThat(Effect.runExit(e)).isEqualTo(Exit.fail("no"));
        assertThat(ran).isFalse();
    }

    @Test
    void catchAllRecoversTypedFailureButNotDefect() {
        Effect<Integer, String> failing = Effect.<Integer, String>fail("no").catchAll(e -> Effect.<Integer, String>succeed(e.length()));
        assertThat(Effect.runSync(failing)).isEqualTo(2);
        Effect<Integer, String> dying = Effect.<Integer, String>die(new RuntimeException("d")).catchAll(e -> Effect.<Integer, String>succeed(0));
        assertThat(Effect.runExit(dying).cause().hasDies()).isTrue();
    }

    @Test
    void catchTagHandlesOnlyMatchingTag() {
        Effect<String, Err> notFound = Effect.<String, Err>fail(new Err("NotFound", "x"));
        Effect<String, Err> recovered = notFound.catchTag("NotFound", e -> Effect.succeed("recovered"));
        assertThat(Effect.runSync(recovered)).isEqualTo("recovered");
        Effect<String, Err> other = notFound.catchTag("Other", e -> Effect.succeed("wrong"));
        assertThat(Effect.runExit(other)).isEqualTo(Exit.fail(new Err("NotFound", "x")));
    }

    @Test
    void catchCauseSeesFailuresAndDefects() {
        List<Cause<String>> seen = new ArrayList<>();
        Effect<Integer, String> h1 = Effect.<Integer, String>fail("f").catchCause(c -> {
            seen.add(c);
            return Effect.succeed(1);
        });
        Effect<Integer, String> h2 = Effect.<Integer, String>die(new RuntimeException("d")).catchCause(c -> {
            seen.add(c);
            return Effect.succeed(2);
        });
        assertThat(Effect.runSync(h1)).isEqualTo(1);
        assertThat(Effect.runSync(h2)).isEqualTo(2);
        assertThat(seen.get(0).hasFails()).isTrue();
        assertThat(seen.get(1).hasDies()).isTrue();
    }

    @Test
    void orDieTurnsFailureIntoDefect() {
        Exit<Integer, String> ex = Effect.runExit(Effect.<Integer, String>fail("bad").<String>orDie());
        assertThat(ex).isInstanceOf(Exit.Die.class);
        assertThat(ex.cause().hasFails()).isFalse();
        assertThat(ex.cause().hasDies()).isTrue();
        RuntimeException boom = new RuntimeException("boom");
        Exit<Integer, String> ex2 = Effect.runExit(Effect.<Integer, RuntimeException>fail(boom).<String>orDie());
        assertThat(((Exit.Die<Integer, String>) ex2).defect()).isSameAs(boom);
    }

    @Test
    void orElseSucceedAndIgnore() {
        assertThat(Effect.runSync(Effect.<Integer, String>fail("x").<String>orElseSucceed(7))).isEqualTo(7);
        assertThat(Effect.runExit(Effect.<Integer, String>fail("x").<String>ignore()).isSuccess()).isTrue();
        assertThat(Effect.runExit(Effect.<Integer, String>die(new RuntimeException()).<String>ignore()).isSuccess()).isFalse();
    }

    @Test
    void ensuringRunsOnSuccessAndFailureAndKeepsOutcome() {
        AtomicInteger n = new AtomicInteger();
        Effect<Void, String> fin = Effect.sync(() -> {
            n.incrementAndGet();
            return null;
        });
        assertThat(Effect.runSync(Effect.<Integer, String>succeed(1).ensuring(fin))).isEqualTo(1);
        assertThat(Effect.runExit(Effect.<Integer, String>fail("e").ensuring(fin))).isEqualTo(Exit.fail("e"));
        assertThat(n.get()).isEqualTo(2);
    }

    @Test
    void ensuringFinalizerDefectSurfacesOnSuccess() {
        Exit<Integer, String> ex = Effect.runExit(
                Effect.<Integer, String>succeed(1).ensuring(Effect.die(new RuntimeException("fin"))));
        assertThat(ex.isSuccess()).isFalse();
        assertThat(ex.cause().hasDies()).isTrue();
    }

    @Test
    void ensuringFinalizersNestInnerFirst() {
        List<String> log = new ArrayList<>();
        Effect<Void, String> e = Effect.<String>unit()
                .ensuring(Effect.sync(() -> log.add("inner")))
                .ensuring(Effect.sync(() -> log.add("outer")));
        Effect.runSync(e);
        assertThat(log).containsExactly("inner", "outer");
    }

    @Test
    void exitReifiesOutcome() {
        assertThat(Effect.runSync(Effect.<Integer, String>fail("e").<String>exit())).isEqualTo(Exit.fail("e"));
        assertThat(Effect.runSync(Effect.<Integer, String>succeed(1).<String>exit())).isEqualTo(Exit.succeed(1));
    }

    @Test
    void uninterruptibleDoesNotChangeResult() {
        assertThat(Effect.runSync(Effect.<Integer, String>succeed(3).uninterruptible())).isEqualTo(3);
        assertThat(Effect.runSync(Effect.uninterruptible(Effect.<Integer, String>succeed(4)).interruptible())).isEqualTo(4);
    }

    @Test
    void provideServiceAndServiceOption() {
        Effect<String, String> needs = Effect.<String, String>service(NAME);
        assertThat(Effect.runSync(needs.provideService(NAME, "n"))).isEqualTo("n");
        String none = Effect.runSync(Effect.<String, String>serviceOption(NAME).map(o -> o.isSome() ? "some" : "none"));
        assertThat(none).isEqualTo("none");
        String some = Effect.runSync(Effect.<String, String>serviceOption(NAME).map(o -> o.isSome() ? "some" : "none")
                .provideService(NAME, "n"));
        assertThat(some).isEqualTo("some");
    }

    @Test
    void innerProvideServiceOverridesOuter() {
        Effect<String, String> inner = Effect.<String, String>service(NAME).provideService(NAME, "inner");
        Effect<String, String> outer = inner.provideService(NAME, "outer");
        assertThat(Effect.runSync(outer)).isEqualTo("inner");
    }

    @Test
    void forEachSequentialPreservesOrderAndShortCircuits() {
        List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
        Effect<List<Integer>, String> e = Effect.forEach(List.of(1, 2, 3, 4), i -> Effect.<Integer, String>sync(() -> {
            seen.add(i);
            return i;
        }).flatMap(x -> x == 3 ? Effect.<Integer, String>fail("stop") : Effect.<Integer, String>succeed(x)));
        assertThat(Effect.runExit(e)).isEqualTo(Exit.fail("stop"));
        assertThat(seen).containsExactly(1, 2, 3);
    }

    @Test
    void forEachConcurrencyIsBoundedAndKeepsInputOrder() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        Effect<List<Integer>, String> e = Effect.forEach(List.of(1, 2, 3, 4, 5, 6), i -> Eff.<Integer, String>fn(() -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            Eff.await(Effect.<String>sleep(Duration.ofMillis(60)));
            inFlight.decrementAndGet();
            return i * 2;
        }), Effect.ForEachOptions.concurrency(2));
        assertThat(Effect.runSync(e)).containsExactly(2, 4, 6, 8, 10, 12);
        assertThat(maxInFlight.get()).isLessThanOrEqualTo(2).isGreaterThanOrEqualTo(2);
    }

    @Test
    void forEachUnboundedRunsAllConcurrently() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        Effect<List<Integer>, String> e = Effect.forEach(List.of(1, 2, 3, 4), i -> Eff.<Integer, String>fn(() -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Eff.await(Effect.<String>sleep(Duration.ofMillis(150)));
            inFlight.decrementAndGet();
            return i;
        }), Effect.ForEachOptions.unbounded());
        assertThat(Effect.runSync(e)).containsExactly(1, 2, 3, 4);
        assertThat(maxInFlight.get()).isEqualTo(4);
    }

    @Test
    void forEachConcurrentFailureInterruptsSiblings() {
        AtomicBoolean slowInterrupted = new AtomicBoolean();
        Effect<List<Integer>, String> e = Effect.forEach(List.of(1, 2), i -> i == 1
                ? Effect.<Integer, String>fail("fast")
                : Effect.<String>sleep(Duration.ofSeconds(30)).as(2)
                        .onExit(x -> Effect.sync(() -> slowInterrupted.getAndSet(x.hasInterrupts()))),
                Effect.ForEachOptions.unbounded());
        long t0 = System.nanoTime();
        Exit<List<Integer>, String> ex = Effect.runExit(e);
        assertThat(ex).isEqualTo(Exit.fail("fast"));
        assertThat(slowInterrupted).isTrue();
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(10_000);
    }

    @Test
    void forEachDiscardReturnsNothing() {
        List<Integer> seen = new ArrayList<>();
        Effect<Void, String> e = Effect.forEachDiscard(List.of(1, 2, 3), i -> Effect.<Integer, String>sync(() -> {
            seen.add(i);
            return i;
        }));
        assertThat(Effect.runSync(e)).isNull();
        assertThat(seen).containsExactly(1, 2, 3);
    }

    @Test
    void forEachConcurrencyWithDiscardOption() {
        AtomicInteger n = new AtomicInteger();
        Effect<List<Integer>, String> e = Effect.forEach(List.of(1, 2, 3), i -> Effect.<Integer, String>sync(n::incrementAndGet),
                Effect.ForEachOptions.concurrency(3).withDiscard());
        assertThat(Effect.runSync(e)).isEmpty();
        assertThat(n.get()).isEqualTo(3);
    }

    @Test
    void directStyleAwaitMapsFailuresAndDefects() {
        Effect<Integer, String> e = Eff.fn(() -> Eff.await(Effect.<Integer, String>fail("x")));
        assertThat(Effect.runExit(e)).isEqualTo(Exit.fail("x"));
        Effect<Integer, String> d = Eff.fn(() -> {
            throw new IllegalStateException("thrown");
        });
        assertThat(Effect.runExit(d).cause().hasDies()).isTrue();
    }

    @Test
    void interruptEffectProducesInterruptedExit() {
        Exit<Integer, String> ex = Effect.runExit(Effect.<Integer, String>interrupt());
        assertThat(ex.isInterrupted()).isTrue();
    }

    @Test
    void onExitSeesOutcomeAndPreservesIt() {
        List<Exit<?, ?>> seen = new ArrayList<>();
        Effect<Integer, String> e = Effect.<Integer, String>fail("z").onExit(x -> Effect.sync(() -> seen.add(x)));
        assertThat(Effect.runExit(e)).isEqualTo(Exit.fail("z"));
        assertThat(seen).containsExactly(Exit.fail("z"));
    }
}
