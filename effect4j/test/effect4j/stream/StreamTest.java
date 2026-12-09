package effect4j.stream;

import static org.assertj.core.api.Assertions.*;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Option;
import effect4j.Queue;
import effect4j.Stream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class StreamTest {

    // ---- helpers

    @SafeVarargs
    private static <A> Stream<A, String> of(A... as) {
        return Stream.<A, String>make(as);
    }

    private static <A> List<A> collect(Stream<A, String> s) {
        return Effect.runSync(Stream.runCollect(s));
    }

    private static <A, R> Exit<R, String> exit(Effect<R, String> e) {
        return Effect.runExit(e);
    }

    private static <A> String failureOf(Exit<A, String> ex) {
        assertThat(ex).isInstanceOf(Exit.Failure.class);
        return ((Exit.Failure<A, String>) ex).error();
    }

    private static Effect<Void, String> flag(AtomicBoolean b) {
        return Effect.<Void, String>sync(() -> {
            b.set(true);
            return null;
        });
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ---- constructors

    @Test
    void emptyYieldsNothing() {
        assertThat(collect(Stream.<Integer, String>empty())).isEmpty();
    }

    @Test
    void succeedAndMakePreserveOrder() {
        assertThat(collect(Stream.<Integer, String>succeed(7))).containsExactly(7);
        assertThat(collect(of(3, 1, 2))).containsExactly(3, 1, 2);
    }

    @Test
    void fromIterableKeepsOrder() {
        assertThat(collect(Stream.<String, String>fromIterable(List.of("a", "b", "c")))).containsExactly("a", "b", "c");
    }

    @Test
    void fromEffectEmitsSingleValue() {
        Stream<Integer, String> s = Stream.fromEffect(Effect.<Integer, String>succeed(5));
        assertThat(collect(s)).containsExactly(5);
    }

    @Test
    void fromEffectFailureFailsStream() {
        Stream<Integer, String> s = Stream.fromEffect(Effect.<Integer, String>fail("nope"));
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("nope");
    }

    @Test
    void failStreamFailsWithTypedError() {
        assertThat(failureOf(exit(Stream.runDrain(Stream.<Integer, String>fail("boom"))))).isEqualTo("boom");
    }

    @Test
    void dieStreamBecomesDefect() {
        Exit<List<Integer>, String> ex = exit(Stream.runCollect(Stream.<Integer, String>die(new IllegalStateException("x"))));
        assertThat(ex).isInstanceOf(Exit.Die.class);
    }

    @Test
    void neverIsStoppedByTake() {
        Stream<Integer, String> s = Stream.<Integer, String>never();
        assertThat(collect(s.take(0))).isEmpty();
        assertThat(collect(Stream.concat(of(1, 2), Stream.<Integer, String>never()).take(2))).containsExactly(1, 2);
    }

    // ---- laziness

    @Test
    void constructionDoesNotRunEffects() {
        AtomicInteger n = new AtomicInteger();
        Stream<Integer, String> s = of(1, 2, 3).mapEffect(x -> Effect.<Integer, String>sync(() -> {
            n.incrementAndGet();
            return x;
        }));
        assertThat(n.get()).isZero();
        collect(s);
        assertThat(n.get()).isEqualTo(3);
    }

    @Test
    void streamIsReRunnable() {
        AtomicInteger n = new AtomicInteger();
        Stream<Integer, String> s = Stream.suspend(() -> of(n.incrementAndGet()));
        assertThat(collect(s)).containsExactly(1);
        assertThat(collect(s)).containsExactly(2);
    }

    @Test
    void suspendDefersThunkUntilRun() {
        AtomicBoolean called = new AtomicBoolean();
        Stream<Integer, String> s = Stream.suspend(() -> {
            called.set(true);
            return of(1);
        });
        assertThat(called.get()).isFalse();
        collect(s);
        assertThat(called.get()).isTrue();
    }

    @Test
    void takeStopsPullingUpstream() {
        List<Integer> pulled = new CopyOnWriteArrayList<>();
        Stream<Integer, String> s = of(1, 2, 3, 4, 5).tap(x -> {
            pulled.add(x);
            return Effect.<String>unit();
        });
        assertThat(collect(s.take(2))).containsExactly(1, 2);
        assertThat(pulled).hasSizeLessThanOrEqualTo(3).startsWith(1, 2);
    }

    // ---- transformations

    @Test
    void mapAndFilterCompose() {
        assertThat(collect(of(1, 2, 3, 4).map(x -> x * 10).filter(x -> x > 10))).containsExactly(20, 30, 40);
    }

    @Test
    void mapEffectSequentialOrder() {
        Stream<String, String> s = of(1, 2, 3).mapEffect(x -> Effect.<String, String>succeed("v" + x));
        assertThat(collect(s)).containsExactly("v1", "v2", "v3");
    }

    @Test
    void mapEffectFailureStopsStream() {
        List<Integer> seen = new CopyOnWriteArrayList<>();
        Stream<Integer, String> s = of(1, 2, 3).mapEffect(x -> {
            seen.add(x);
            return x == 2 ? Effect.<Integer, String>fail("bad") : Effect.<Integer, String>succeed(x);
        });
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("bad");
        assertThat(seen).containsExactly(1, 2);
    }

    @Test
    void mapEffectConcurrencyPreservesOrder() {
        Stream<Integer, String> s = of(1, 2, 3, 4, 5, 6).mapEffect(
                x -> Effect.<String>sleep(Duration.ofMillis(x % 2 == 0 ? 5 : 30)).as(x), 4);
        assertThat(collect(s)).containsExactly(1, 2, 3, 4, 5, 6);
    }

    @Test
    void filterEffectKeepsMatching() {
        Stream<Integer, String> s = of(1, 2, 3, 4).filterEffect(x -> Effect.<Boolean, String>succeed(x % 2 == 0));
        assertThat(collect(s)).containsExactly(2, 4);
    }

    @Test
    void tapRunsSideEffectInOrderAndPassesThrough() {
        List<Integer> side = new CopyOnWriteArrayList<>();
        Stream<Integer, String> s = of(1, 2, 3).tap(x -> Effect.<Void, String>sync(() -> {
            side.add(x);
            return null;
        }));
        assertThat(collect(s)).containsExactly(1, 2, 3);
        assertThat(side).containsExactly(1, 2, 3);
    }

    @Test
    void flatMapConcatenatesInnerStreamsInOrder() {
        Stream<String, String> s = of(1, 2, 3).flatMap(x -> of(x + "a", x + "b"));
        assertThat(collect(s)).containsExactly("1a", "1b", "2a", "2b", "3a", "3b");
    }

    @Test
    void flatMapInnerFailurePropagates() {
        Stream<Integer, String> s = of(1, 2).flatMap(x -> x == 2 ? Stream.<Integer, String>fail("inner") : of(x));
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("inner");
    }

    @Test
    void concatRunsSecondAfterFirst() {
        assertThat(collect(of(1, 2).concat(of(3)))).containsExactly(1, 2, 3);
    }

    @Test
    void concatDoesNotRunSecondAfterFailure() {
        AtomicBoolean second = new AtomicBoolean();
        Stream<Integer, String> s = Stream.<Integer, String>fail("e")
                .concat(Stream.<Integer, String>suspend(() -> {
                    second.set(true);
                    return of(1);
                }));
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("e");
        assertThat(second.get()).isFalse();
    }

    @Test
    void takeUntilIncludesMatchingElement() {
        assertThat(collect(of(1, 2, 3, 4).takeUntil(x -> x == 3))).containsExactly(1, 2, 3);
    }

    @Test
    void mapErrorTransformsFailure() {
        Stream<Integer, String> s = Stream.<Integer, String>fail("e");
        Stream<Integer, Integer> mapped = Stream.mapError(s, String::length);
        Exit<List<Integer>, Integer> ex = Effect.runExit(Stream.runCollect(mapped));
        assertThat(ex).isInstanceOf(Exit.Failure.class);
        assertThat(((Exit.Failure<List<Integer>, Integer>) ex).error()).isEqualTo(1);
    }

    @Test
    void errorAfterEmitsKeepsEarlierElementsForRunForEach() {
        List<Integer> seen = new ArrayList<>();
        Stream<Integer, String> s = of(1, 2).concat(Stream.<Integer, String>fail("late"));
        Exit<Void, String> ex = exit(Stream.runForEach(s, x -> Effect.<Void, String>sync(() -> {
            seen.add(x);
            return null;
        })));
        assertThat(failureOf(ex)).isEqualTo("late");
        assertThat(seen).containsExactly(1, 2);
    }

    // ---- running

    @Test
    void runForEachWithEffectCallbackFailureStops() {
        List<Integer> seen = new ArrayList<>();
        Exit<Void, String> ex = exit(Stream.runForEach(of(1, 2, 3), x -> {
            seen.add(x);
            return x == 2 ? Effect.<Void, String>fail("cb") : Effect.<String>unit();
        }));
        assertThat(failureOf(ex)).isEqualTo("cb");
        assertThat(seen).containsExactly(1, 2);
    }

    @Test
    void runDrainRunsAllEffects() {
        AtomicInteger n = new AtomicInteger();
        Stream<Integer, String> s = of(1, 2, 3).tap(x -> Effect.<Void, String>sync(() -> {
            n.incrementAndGet();
            return null;
        }));
        Effect.runSync(Stream.runDrain(s));
        assertThat(n.get()).isEqualTo(3);
    }

    @Test
    void runWithSinkCollectAll() {
        List<Integer> out = Effect.runSync(Stream.run(of(1, 2, 3), Sink.<Integer, String>collectAll()));
        assertThat(out).containsExactly(1, 2, 3);
    }

    @Test
    void transduceWithSinkEmitsSinkResult() {
        Stream<List<Integer>, String> s = of(1, 2, 3).transduce(Sink.<Integer, String>collectAll());
        assertThat(collect(s)).containsExactly(List.of(1, 2, 3));
    }

    // ---- resources

    @Test
    void ensuringRunsOnNormalCompletion() {
        AtomicBoolean released = new AtomicBoolean();
        collect(of(1, 2).ensuring(flag(released)));
        assertThat(released.get()).isTrue();
    }

    @Test
    void ensuringRunsOnFailure() {
        AtomicBoolean released = new AtomicBoolean();
        exit(Stream.runDrain(Stream.<Integer, String>fail("x").ensuring(flag(released))));
        assertThat(released.get()).isTrue();
    }

    @Test
    void takeReleasesResourcesEarly() {
        AtomicBoolean released = new AtomicBoolean();
        Stream<Integer, String> s = Stream.concat(of(1, 2, 3), Stream.<Integer, String>never()).ensuring(flag(released));
        assertThat(collect(s.take(2))).containsExactly(1, 2);
        assertThat(released.get()).isTrue();
    }

    @Test
    void takeUntilReleasesResourcesEarly() {
        AtomicBoolean released = new AtomicBoolean();
        Stream<Integer, String> s = of(1, 2, 3, 4).ensuring(flag(released));
        assertThat(collect(s.takeUntil(x -> x == 2))).containsExactly(1, 2);
        assertThat(released.get()).isTrue();
    }

    @Test
    void acquireReleaseReleasesAfterUse() {
        AtomicBoolean released = new AtomicBoolean();
        Stream<String, String> s = Stream.acquireRelease(Effect.<String, String>succeed("res"), r -> flag(released));
        assertThat(collect(s)).containsExactly("res");
        assertThat(released.get()).isTrue();
    }

    @Test
    void failingCallbackStillReleases() {
        AtomicBoolean released = new AtomicBoolean();
        Exit<Void, String> ex = exit(Stream.runForEach(of(1, 2).ensuring(flag(released)),
                x -> Effect.<Void, String>fail("cb")));
        assertThat(failureOf(ex)).isEqualTo("cb");
        assertThat(released.get()).isTrue();
    }

    // ---- text

    @Test
    void splitLinesAcrossChunkBoundaries() {
        Stream<String, String> s = of("he", "llo\nwor", "ld\n", "!").splitLines();
        assertThat(collect(s)).containsExactly("hello", "world", "!");
    }

    @Test
    void splitLinesHandlesCrLfSplitAcrossChunks() {
        Stream<String, String> s = of("a\r", "\nb\r\nc").splitLines();
        assertThat(collect(s)).containsExactly("a", "b", "c");
    }

    @Test
    void splitLinesKeepsEmptyLines() {
        assertThat(collect(of("a\n\nb\n").splitLines())).containsExactly("a", "", "b");
    }

    @Test
    void decodeTextJoinsMultibyteSplitAcrossChunks() {
        byte[] euro = b("€"); // 3 bytes
        Stream<byte[], String> bytes = Stream.make(new byte[][] {
            Arrays.copyOfRange(euro, 0, 1), Arrays.copyOfRange(euro, 1, 3), b("x")
        });
        String joined = String.join("", collect(bytes.decodeText()));
        assertThat(joined).isEqualTo("€x");
    }

    @Test
    void decodeTextThenSplitLinesSseFraming() {
        byte[] all = b("data: héllo\n\ndata: w\n");
        List<byte[]> chunks = new ArrayList<>();
        for (int i = 0; i < all.length; i += 3) chunks.add(Arrays.copyOfRange(all, i, Math.min(all.length, i + 3)));
        Stream<String, String> lines = Stream.<byte[], String>fromIterable(chunks).decodeText().splitLines();
        assertThat(collect(lines)).containsExactly("data: héllo", "", "data: w");
    }

    // ---- misc / concurrency

    @Test
    void paginateFollowsCursorUntilNone() {
        Stream<Integer, String> s = Stream.<Integer, Integer, String>paginateS(0, n -> Effect.<Stream.Page<Integer, Integer>, String>succeed(
                new Stream.Page<>(List.of(n * 10, n * 10 + 1), n < 2 ? Option.some(n + 1) : Option.none())));
        assertThat(collect(s)).containsExactly(0, 1, 10, 11, 20, 21);
    }

    @Test
    void unwrapRunsEffectOnPullAndFlattens() {
        Stream<Integer, String> s = Stream.unwrap(Effect.<Stream<Integer, String>, String>succeed(of(1, 2)));
        assertThat(collect(s)).containsExactly(1, 2);
        Stream<Integer, String> bad = Stream.unwrap(Effect.<Stream<Integer, String>, String>fail("u"));
        assertThat(failureOf(exit(Stream.runCollect(bad)))).isEqualTo("u");
    }

    @Test
    void mergeEmitsAllElementsFromBothSides() {
        List<Integer> out = collect(of(1, 2, 3).merge(of(10, 20, 30)));
        List<Integer> sorted = new ArrayList<>(out);
        Collections.sort(sorted);
        assertThat(sorted).containsExactly(1, 2, 3, 10, 20, 30);
        assertThat(out.indexOf(1)).isLessThan(out.indexOf(2));
        assertThat(out.indexOf(10)).isLessThan(out.indexOf(20));
    }

    @Test
    void mergeInterleavesSlowAndFastSidesConcurrently() {
        Stream<String, String> slow = Stream.fromEffect(Effect.<String>sleep(Duration.ofMillis(200)).as("slow"));
        Stream<String, String> fast = of("f1", "f2");
        long t0 = System.nanoTime();
        List<String> out = collect(slow.merge(fast));
        assertThat(out).hasSize(3);
        assertThat(out.get(0)).startsWith("f");
        assertThat(out.get(2)).isEqualTo("slow");
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(2000);
    }

    @Test
    void mergePropagatesFailure() {
        Stream<Integer, String> s = Stream.concat(of(1), Stream.<Integer, String>never()).merge(Stream.<Integer, String>fail("m"));
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("m");
    }

    @Test
    void interruptWhenEndsNeverStreamAndReleases() {
        AtomicBoolean released = new AtomicBoolean();
        Stream<Integer, String> s = Stream.<Integer, String>never().ensuring(flag(released))
                .interruptWhen(Effect.<String>sleep(Duration.ofMillis(50)));
        assertThat(collect(s)).isEmpty();
        assertThat(released.get()).isTrue();
    }

    @Test
    void interruptWhenFailurePropagates() {
        Stream<Integer, String> s = Stream.<Integer, String>never().interruptWhen(Effect.<Void, String>fail("sig"));
        assertThat(failureOf(exit(Stream.runCollect(s)))).isEqualTo("sig");
    }

    @Test
    void debounceEmitsOnlyLastOfBurst() {
        Stream<Integer, String> s = of(1, 2, 3).debounce(Duration.ofMillis(50));
        assertThat(collect(s)).containsExactly(3);
    }

    @Test
    void fromQueueDrainsUntilEnd() {
        Queue<Integer, String> q = Effect.runSync(Queue.<Integer, String, String>unbounded());
        Queue.offerUnsafe(q, 1);
        Queue.offerUnsafe(q, 2);
        Queue.endUnsafe(q);
        assertThat(collect(Stream.<Integer, String>fromQueue(q))).containsExactly(1, 2);
    }
}
