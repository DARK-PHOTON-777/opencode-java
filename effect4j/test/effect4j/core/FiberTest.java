package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Scope;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
class FiberTest {

    private static Effect<Void, String> sleep(long ms) {
        return Effect.sleep(Duration.ofMillis(ms));
    }

    private static Effect<Void, String> neverEnding() {
        return sleep(60_000);
    }

    @Test
    void forkThenJoinReturnsValue() {
        Effect<Integer, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> f = Eff.await(Effect.<Integer, String, String>fork(Effect.<Integer, String>succeed(21).map(x -> x * 2)));
            return Eff.await(f.join());
        });
        assertThat(Effect.runSync(eff)).isEqualTo(42);
    }

    @Test
    void joinPropagatesTypedFailure() {
        Effect<Integer, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> f = Eff.await(Effect.<Integer, String, String>fork(Effect.<Integer, String>fail("bad")));
            return Eff.await(f.join());
        });
        assertThat(Effect.runExit(eff)).isEqualTo(Exit.fail("bad"));
    }

    @Test
    void awaitYieldsExitWithoutFailing() {
        Effect<Exit<Integer, String>, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> f = Eff.await(Effect.<Integer, String, String>fork(Effect.<Integer, String>fail("bad")));
            return Eff.await(f.<String>await());
        });
        assertThat(Effect.runSync(eff)).isEqualTo(Exit.fail("bad"));
    }

    @Test
    void forkedFiberRunsConcurrently() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Effect<Integer, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> f = Eff.await(Effect.<Integer, String, String>fork(Effect.sync(() -> {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                return 1;
            })));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(f.isDone()).isFalse();
            release.countDown();
            return Eff.await(f.join());
        });
        assertThat(Effect.runSync(eff)).isEqualTo(1);
    }

    @Test
    void interruptingSleepingFiberYieldsInterruptedExit() {
        Effect<Exit<Void, String>, String> eff = Eff.fn(() -> {
            Fiber<Void, String> f = Eff.await(Effect.<Void, String, String>fork(neverEnding()));
            return Eff.await(f.<String>interrupt());
        });
        Exit<Void, String> ex = Effect.runSync(eff);
        assertThat(ex.isSuccess()).isFalse();
        assertThat(ex.hasInterrupts()).isTrue();
        assertThat(ex.isInterrupted()).isTrue();
    }

    @Test
    void interruptRunsEnsuringFinalizer() {
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch started = new CountDownLatch(1);
        Effect<Void, String> body = Effect.<Void, String>sync(() -> {
            started.countDown();
            return null;
        }).andThen(neverEnding()).ensuring(Effect.sync(() -> cleaned.getAndSet(true)));
        Effect<Void, String> eff = Eff.fn(() -> {
            Fiber<Void, String> f = Eff.await(Effect.<Void, String, String>fork(body));
            try {
                started.await();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            Eff.await(f.<String>interrupt());
            return null;
        });
        Effect.runSync(eff);
        assertThat(cleaned).isTrue();
    }

    @Test
    void finalizersOfInterruptedFiberRunNewestFirst() {
        List<String> log = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        CountDownLatch started = new CountDownLatch(1);
        Effect<Void, String> body = Effect.scoped(Eff.fn(() -> {
            Eff.await(Effect.<String>addFinalizer(x -> Effect.sync(() -> log.add("outer"))));
            Eff.await(Effect.<String>addFinalizer(x -> Effect.sync(() -> log.add("inner"))));
            started.countDown();
            Eff.await(neverEnding());
            return null;
        }));
        Effect<Void, String> eff = Eff.fn(() -> {
            Fiber<Void, String> f = Eff.await(Effect.<Void, String, String>fork(body));
            try {
                started.await();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            Eff.await(f.<String>interrupt());
            return null;
        });
        Effect.runSync(eff);
        assertThat(log).containsExactly("inner", "outer");
    }

    @Test
    void uninterruptibleRegionCompletesBeforeInterruptTakesEffect() {
        AtomicBoolean finished = new AtomicBoolean();
        CountDownLatch inRegion = new CountDownLatch(1);
        Effect<Void, String> region = Effect.<Void, String>sync(() -> {
            inRegion.countDown();
            return null;
        }).andThen(sleep(300)).andThen(Effect.<Void, String>sync(() -> {
            finished.set(true);
            return null;
        })).uninterruptible();
        Effect<Exit<Void, String>, String> eff = Eff.fn(() -> {
            Fiber<Void, String> f = Eff.await(Effect.<Void, String, String>fork(region.andThen(neverEnding())));
            try {
                inRegion.await();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            return Eff.await(f.<String>interrupt());
        });
        Exit<Void, String> ex = Effect.runSync(eff);
        assertThat(finished).isTrue();
        assertThat(ex.isInterrupted()).isTrue();
    }

    @Test
    void supervisedChildIsInterruptedWhenParentFiberEnds() throws Exception {
        AtomicBoolean childCleaned = new AtomicBoolean();
        CountDownLatch childStarted = new CountDownLatch(1);
        Effect<Void, String> child = Effect.<Void, String>sync(() -> {
            childStarted.countDown();
            return null;
        }).andThen(neverEnding()).ensuring(Effect.sync(() -> childCleaned.getAndSet(true)));
        Effect<Void, String> parent = Eff.fn(() -> {
            Eff.await(Effect.<Void, String, String>fork(child));
            childStarted.await();
            return null;
        });
        Fiber<Void, String> pf = Effect.runSync(Effect.<Void, String, String>forkDaemon(parent));
        Effect.runSync(pf.<String>await());
        assertThat(childCleaned).isTrue();
    }

    @Test
    void daemonFiberOutlivesForkingFiber() throws Exception {
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch started = new CountDownLatch(1);
        Effect<Void, String> daemon = Effect.<Void, String>sync(() -> {
            started.countDown();
            return null;
        }).andThen(neverEnding()).ensuring(Effect.sync(() -> cleaned.getAndSet(true)));
        Fiber<Void, String> outer = Effect.runSync(Effect.<Void, String, String>forkDaemon(Eff.fn(() -> {
            Fiber<Void, String> d = Eff.await(Effect.<Void, String, String>forkDaemon(daemon));
            started.await();
            return null;
        })));
        Effect.runSync(outer.<String>await());
        Thread.sleep(100);
        assertThat(cleaned).isFalse();
    }

    @Test
    void forkScopedFiberIsInterruptedWhenScopeCloses() {
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch started = new CountDownLatch(1);
        Effect<Void, String> work = Effect.<Void, String>sync(() -> {
            started.countDown();
            return null;
        }).andThen(neverEnding()).ensuring(Effect.sync(() -> cleaned.getAndSet(true)));
        Effect<Void, String> eff = Effect.scoped(Eff.fn(() -> {
            Eff.await(Effect.<Void, String, String>forkScoped(work));
            started.await();
            return null;
        }));
        Effect.runSync(eff);
        assertThat(cleaned).isTrue();
    }

    @Test
    void forkInTiesFiberToGivenScope() {
        Scope.Closeable sc = Scope.makeUnsafe();
        Fiber<Void, String> f = Effect.runSync(Effect.<Void, String, String>forkIn(neverEnding(), sc));
        assertThat(f.isDone()).isFalse();
        Effect.runSync(Scope.<String>close(sc, Exit.succeed(null)));
        assertThat(f.isDone()).isTrue();
        assertThat(f.pollExit().isInterrupted()).isTrue();
    }

    @Test
    void awaitAllCollectsExitsInOrder() {
        Effect<List<Exit<Integer, String>>, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> a = Eff.await(Effect.<Integer, String, String>fork(Effect.succeed(1)));
            Fiber<Integer, String> b = Eff.await(Effect.<Integer, String, String>fork(Effect.fail("x")));
            return Eff.await(Fiber.<Integer, String, String>awaitAll(List.of(a, b)));
        });
        assertThat(Effect.runSync(eff)).containsExactly(Exit.succeed(1), Exit.fail("x"));
    }

    @Test
    void interruptAllInterruptsEveryFiber() {
        AtomicInteger interrupted = new AtomicInteger();
        Effect<Void, String> w = neverEnding().onExit(x -> Effect.sync(() -> {
            if (x.hasInterrupts()) interrupted.incrementAndGet();
            return null;
        }));
        Effect<Void, String> eff = Eff.fn(() -> {
            Fiber<Void, String> a = Eff.await(Effect.<Void, String, String>fork(w));
            Fiber<Void, String> b = Eff.await(Effect.<Void, String, String>fork(w));
            Thread.sleep(100);
            return Eff.await(Fiber.<Void, String, String>interruptAll(List.of(a, b)));
        });
        Effect.runSync(eff);
        assertThat(interrupted.get()).isEqualTo(2);
    }

    @Test
    void interruptingAlreadyFinishedFiberReturnsItsExit() {
        Effect<Exit<Integer, String>, String> eff = Eff.fn(() -> {
            Fiber<Integer, String> f = Eff.await(Effect.<Integer, String, String>fork(Effect.succeed(9)));
            Eff.await(f.join());
            return Eff.await(f.<String>interrupt());
        });
        assertThat(Effect.runSync(eff)).isEqualTo(Exit.succeed(9));
    }
}
