package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Scope;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ScopeTest {
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());

    private Effect<Void, String> note(String s) {
        return Effect.sync(() -> {
            log.add(s);
            return (Void) null;
        });
    }

    @Test
    void finalizersRunNewestFirstOnClose() {
        Scope.Closeable sc = Scope.makeUnsafe();
        Eff.run(sc.<String>addFinalizerEffect(note("a")), effect4j.Context.empty());
        Eff.run(sc.<String>addFinalizerEffect(note("b")), effect4j.Context.empty());
        Eff.run(sc.<String>addFinalizerEffect(note("c")), effect4j.Context.empty());
        assertThat(Effect.runExit(Scope.<String>close(sc, Exit.succeed(null))).isSuccess()).isTrue();
        assertThat(log).containsExactly("c", "b", "a");
        assertThat(sc.isClosed()).isTrue();
    }

    @Test
    void closeIsIdempotent() {
        Scope.Closeable sc = Scope.makeUnsafe();
        sc.addFinalizerUnsafe(x -> note("once"));
        Effect.runSync(Scope.<String>close(sc, Exit.succeed(null)));
        Effect.runSync(Scope.<String>close(sc, Exit.succeed(null)));
        assertThat(log).containsExactly("once");
    }

    @Test
    void finalizerAddedAfterCloseRunsImmediately() {
        Scope.Closeable sc = Scope.makeUnsafe();
        Effect.runSync(Scope.<String>close(sc, Exit.succeed(null)));
        sc.addFinalizerUnsafe(x -> note("late"));
        assertThat(log).containsExactly("late");
    }

    @Test
    void finalizerReceivesTheClosingExit() {
        AtomicReference<Exit<?, ?>> seen = new AtomicReference<>();
        Scope.Closeable sc = Scope.makeUnsafe();
        sc.addFinalizerUnsafe(x -> {
            seen.set(x);
            return Effect.unit();
        });
        Effect.runSync(Scope.<String>close(sc, Exit.fail("boom")));
        assertThat(seen.get()).isEqualTo(Exit.fail("boom"));
    }

    @Test
    void failingFinalizerDoesNotStopOthersAndSurfaces() {
        Scope.Closeable sc = Scope.makeUnsafe();
        sc.addFinalizerUnsafe(x -> note("first-registered"));
        sc.addFinalizerUnsafe(x -> Effect.die(new RuntimeException("fin-fail")));
        sc.addFinalizerUnsafe(x -> note("last-registered"));
        Exit<Void, String> ex = Effect.runExit(Scope.<String>close(sc, Exit.succeed(null)));
        assertThat(log).containsExactly("last-registered", "first-registered");
        assertThat(ex.isSuccess()).isFalse();
        assertThat(ex.cause().hasDies()).isTrue();
    }

    @Test
    void forkedChildClosesWithParentBeforeParentsEarlierFinalizers() {
        Scope.Closeable parent = Scope.makeUnsafe();
        parent.addFinalizerUnsafe(x -> note("parent-early"));
        Scope.Closeable child = parent.forkUnsafe();
        child.addFinalizerUnsafe(x -> note("child"));
        Effect.runSync(Scope.<String>close(parent, Exit.succeed(null)));
        assertThat(log).containsExactly("child", "parent-early");
        assertThat(child.isClosed()).isTrue();
    }

    @Test
    void childClosedEarlyIsNotClosedAgainByParent() {
        Scope.Closeable parent = Scope.makeUnsafe();
        Scope.Closeable child = parent.forkUnsafe();
        child.addFinalizerUnsafe(x -> note("child"));
        Effect.runSync(Scope.<String>close(child, Exit.succeed(null)));
        Effect.runSync(Scope.<String>close(parent, Exit.succeed(null)));
        assertThat(log).containsExactly("child");
    }

    @Test
    void scopedClosesAfterBodyInReverseOrder() {
        Effect<Integer, String> eff = Effect.scoped(Eff.fn(() -> {
            Eff.await(Effect.<String>addFinalizer(x -> note("f1")));
            Eff.await(Effect.<String>addFinalizer(x -> note("f2")));
            log.add("body");
            return 5;
        }));
        assertThat(Effect.runSync(eff)).isEqualTo(5);
        assertThat(log).containsExactly("body", "f2", "f1");
    }

    @Test
    void scopedRunsFinalizersOnFailureWithFailureExit() {
        AtomicReference<Exit<?, ?>> seen = new AtomicReference<>();
        Effect<Integer, String> eff = Effect.scoped(Eff.fn(() -> {
            Eff.await(Effect.<String>addFinalizer(x -> {
                seen.set(x);
                return note("released");
            }));
            return Eff.await(Effect.<Integer, String>fail("nope"));
        }));
        assertThat(Effect.runExit(eff)).isEqualTo(Exit.fail("nope"));
        assertThat(log).containsExactly("released");
        assertThat(seen.get()).isEqualTo(Exit.fail("nope"));
    }

    @Test
    void acquireReleaseReleasesWithResourceWhenScopeEnds() {
        Effect<String, String> eff = Effect.scoped(Eff.fn(() -> {
            String r = Eff.await(Effect.<String, String>acquireRelease(
                    Effect.sync(() -> {
                        log.add("acquire");
                        return "res";
                    }),
                    (res, x) -> note("release " + res)));
            log.add("use " + r);
            return r;
        }));
        assertThat(Effect.runSync(eff)).isEqualTo("res");
        assertThat(log).containsExactly("acquire", "use res", "release res");
    }

    @Test
    void acquireUseReleaseReleasesOnFailure() {
        Effect<Integer, String> eff = Effect.<String, String, Integer>acquireUseRelease(
                Effect.succeed("r"),
                r -> Effect.<Integer, String>fail("use failed"),
                (r, x) -> note("rel " + r));
        assertThat(Effect.runExit(eff)).isEqualTo(Exit.fail("use failed"));
        assertThat(log).containsExactly("rel r");
    }

    @Test
    void scopeUseClosesScopeAndProvidesIt() {
        Scope.Closeable sc = Scope.makeUnsafe();
        Effect<Boolean, String> eff = sc.use(Eff.fn(() -> {
            Scope cur = Eff.await(Scope.<String>current());
            return cur == sc;
        }));
        assertThat(Effect.runSync(eff)).isTrue();
        assertThat(sc.isClosed()).isTrue();
    }

    @Test
    void addFinalizerWithoutScopeDies() {
        assertThat(Effect.runExit(Effect.<String>addFinalizer(x -> Effect.unit())).cause().hasDies()).isTrue();
    }
}
