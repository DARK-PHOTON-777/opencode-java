package effect4j.data;

import static org.assertj.core.api.Assertions.*;

import effect4j.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConcurrencyPrimitivesTest {

    private static <A, E> A run(Effect<A, E> e) {
        return Effect.runSync(e);
    }

    // ---- Deferred
    @Test
    void deferredSucceedThenAwait() {
        Deferred<Integer, String> d = Deferred.makeUnsafe();
        assertThat(Deferred.isDoneUnsafe(d)).isFalse();
        assertThat(run(Deferred.<Integer, String, Object>succeed(d, 4))).isTrue();
        assertThat(run(Deferred.<Integer, String, Object>await(d))).isEqualTo(4);
        assertThat(run(Deferred.<Integer, String, Object>isDone(d))).isTrue();
    }

    @Test
    void deferredFirstCompletionWins() {
        Deferred<Integer, String> d = Deferred.makeUnsafe();
        assertThat(Deferred.doneUnsafe(d, Exit.succeed(1))).isTrue();
        assertThat(Deferred.doneUnsafe(d, Exit.succeed(2))).isFalse();
        assertThat(run(Deferred.<Integer, String, Object>await(d))).isEqualTo(1);
    }

    @Test
    void deferredFailPropagatesTypedError() {
        Deferred<Integer, String> d = Deferred.makeUnsafe();
        run(Deferred.<Integer, String, Object>fail(d, "bad"));
        Exit<Integer, String> ex = Effect.runExit(Deferred.<Integer, String, Object>await(d));
        assertThat(ex).isEqualTo(Exit.fail("bad"));
    }

    @Test
    void deferredAwaitBlocksUntilCompletedFromAnotherThread() throws Exception {
        Deferred<String, Object> d = Deferred.makeUnsafe();
        AtomicInteger seen = new AtomicInteger();
        Thread t = Thread.ofVirtual().start(() -> {
            assertThat(Effect.runSync(Deferred.<String, Object, Object>await(d))).isEqualTo("go");
            seen.incrementAndGet();
        });
        Thread.sleep(50);
        assertThat(seen.get()).isZero();
        Deferred.doneUnsafe(d, Exit.succeed("go"));
        t.join(2000);
        assertThat(seen.get()).isEqualTo(1);
    }

    @Test
    void deferredInterruptCompletesAsInterrupt() {
        Deferred<Integer, String> d = Deferred.makeUnsafe();
        run(Deferred.<Integer, String, Object>interrupt(d));
        assertThat(Effect.runExit(Deferred.<Integer, String, Object>await(d)).isInterrupted()).isTrue();
    }

    // ---- Ref
    @Test
    void refBasics() {
        Ref<Integer> r = run(Ref.<Integer, Object>make(1));
        run(Ref.<Integer, Object>set(r, 5));
        run(Ref.<Integer, Object>update(r, x -> x + 1));
        assertThat(run(Ref.<Integer, Object>get(r))).isEqualTo(6);
        assertThat(Ref.getUnsafe(r)).isEqualTo(6);
        assertThat(run(Ref.<Integer, Object>getAndUpdate(r, x -> x * 2))).isEqualTo(6);
        assertThat(run(Ref.<Integer, Object>updateAndGet(r, x -> x + 1))).isEqualTo(13);
    }

    @Test
    void refModifyReturnsValueAndSetsState() {
        Ref<Integer> r = Ref.makeUnsafe(10);
        String out = run(Ref.<Integer, String, Object>modify(r, x -> new Ref.Pair<>("was " + x, x + 1)));
        assertThat(out).isEqualTo("was 10");
        assertThat(Ref.getUnsafe(r)).isEqualTo(11);
    }

    @Test
    void refUpdateIsAtomicUnderContention() throws Exception {
        Ref<Integer> r = Ref.makeUnsafe(0);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            ts.add(Thread.ofVirtual().start(() -> {
                for (int j = 0; j < 100; j++) Effect.runSync(Ref.<Integer, Object>update(r, x -> x + 1));
            }));
        }
        for (Thread t : ts) t.join();
        assertThat(Ref.getUnsafe(r)).isEqualTo(5000);
    }

    // ---- Queue
    @Test
    void queueUnboundedFifo() {
        Queue<Integer, Object> q = run(Queue.<Integer, Object, Object>unbounded());
        assertThat(Queue.offerUnsafe(q, 1)).isTrue();
        run(Queue.<Integer, Object, Object>offer(q, 2));
        assertThat(run(Queue.<Integer, Object>take(q))).isEqualTo(1);
        assertThat(run(Queue.<Integer, Object>take(q))).isEqualTo(2);
        assertThat(run(Queue.<Integer, Object, Object>size(q))).isZero();
    }

    @Test
    void queuePollIsNonBlocking() {
        Queue<Integer, Object> q = Queue.unboundedUnsafe();
        assertThat(run(Queue.<Integer, Object, Object>poll(q))).isEqualTo(Option.none());
        Queue.offerUnsafe(q, 7);
        assertThat(run(Queue.<Integer, Object, Object>poll(q))).isEqualTo(Option.some(7));
    }

    @Test
    void queueSlidingDropsOldest() {
        Queue<Integer, Object> q = run(Queue.<Integer, Object, Object>sliding(2));
        for (int i = 1; i <= 4; i++) Queue.offerUnsafe(q, i);
        assertThat(run(Queue.<Integer, Object, Object>clear(q))).containsExactly(3, 4);
    }

    @Test
    void queueDroppingRejectsNewWhenFull() {
        Queue<Integer, Object> q = run(Queue.<Integer, Object, Object>dropping(2));
        assertThat(Queue.offerUnsafe(q, 1)).isTrue();
        assertThat(Queue.offerUnsafe(q, 2)).isTrue();
        assertThat(Queue.offerUnsafe(q, 3)).isFalse();
        assertThat(run(Queue.<Integer, Object, Object>clear(q))).containsExactly(1, 2);
    }

    @Test
    void queueBoundedOfferBlocksUntilTake() throws Exception {
        Queue<Integer, Object> q = run(Queue.<Integer, Object, Object>bounded(1));
        run(Queue.<Integer, Object, Object>offer(q, 1));
        AtomicInteger done = new AtomicInteger();
        Thread t = Thread.ofVirtual().start(() -> {
            Effect.runSync(Queue.<Integer, Object, Object>offer(q, 2));
            done.set(1);
        });
        Thread.sleep(50);
        assertThat(done.get()).isZero();
        assertThat(run(Queue.<Integer, Object>take(q))).isEqualTo(1);
        t.join(2000);
        assertThat(done.get()).isEqualTo(1);
        assertThat(run(Queue.<Integer, Object>take(q))).isEqualTo(2);
    }

    @Test
    void queueEndDrainsThenFailsWithDone() {
        Queue<Integer, Object> q = Queue.unboundedUnsafe();
        Queue.offerUnsafe(q, 1);
        assertThat(Queue.endUnsafe(q)).isTrue();
        assertThat(Queue.offerUnsafe(q, 2)).isFalse();
        assertThat(run(Queue.<Integer, Object>take(q))).isEqualTo(1);
        Exit<Integer, Object> ex = Effect.runExit(Queue.take(q));
        assertThat(ex).isEqualTo(Exit.fail(Queue.DONE));
    }

    @Test
    void queueFailCauseSurfacesErrorAfterDrain() {
        Queue<Integer, String> q = Queue.unboundedUnsafe();
        Queue.offerUnsafe(q, 1);
        Queue.failCauseUnsafe(q, Cause.fail("boom"));
        assertThat(run(Queue.<Integer, String>take(q))).isEqualTo(1);
        assertThat(Effect.runExit(Queue.take(q))).isEqualTo(Exit.fail("boom"));
    }

    @Test
    void queueShutdownReleasesBlockedTaker() throws Exception {
        Queue<Integer, Object> q = Queue.unboundedUnsafe();
        List<Exit<Integer, Object>> res = Collections.synchronizedList(new ArrayList<>());
        Thread t = Thread.ofVirtual().start(() -> res.add(Effect.runExit(Queue.take(q))));
        Thread.sleep(50);
        assertThat(Queue.shutdownUnsafe(q)).isTrue();
        t.join(2000);
        assertThat(res).containsExactly(Exit.fail(Queue.DONE));
        assertThat(Queue.isShutdown(q)).isTrue();
        assertThat(Queue.shutdownUnsafe(q)).isFalse();
    }

    @Test
    void queueProducerConsumer() throws Exception {
        Queue<Integer, Object> q = Queue.unboundedUnsafe();
        List<Integer> got = Collections.synchronizedList(new ArrayList<>());
        Thread consumer = Thread.ofVirtual().start(() -> {
            while (true) {
                Exit<Integer, Object> ex = Effect.runExit(Queue.take(q));
                if (ex instanceof Exit.Success<Integer, Object> s) got.add(s.value());
                else break;
            }
        });
        List<Thread> producers = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            final int base = p * 100;
            producers.add(Thread.ofVirtual().start(() -> {
                for (int i = 0; i < 100; i++) Queue.offerUnsafe(q, base + i);
            }));
        }
        for (Thread t : producers) t.join();
        Queue.endUnsafe(q);
        consumer.join(5000);
        assertThat(got).hasSize(400).doesNotHaveDuplicates();
    }

    // ---- PubSub
    @Test
    void pubsubFanOutToAllSubscribers() {
        PubSub<String> ps = run(PubSub.<String, Object>unbounded());
        Queue<String, Object> a = run(PubSub.subscribe(ps));
        Queue<String, Object> b = run(PubSub.subscribe(ps));
        run(PubSub.<String, Object>publish(ps, "x"));
        PubSub.publishUnsafe(ps, "y");
        assertThat(run(Queue.<String, Object, Object>clear(a))).containsExactly("x", "y");
        assertThat(run(Queue.<String, Object, Object>clear(b))).containsExactly("x", "y");
    }

    @Test
    void pubsubLateSubscriberMissesEarlierMessages() {
        PubSub<Integer> ps = PubSub.unboundedUnsafe();
        PubSub.publishUnsafe(ps, 1);
        Queue<Integer, Object> q = run(PubSub.subscribe(ps));
        PubSub.publishUnsafe(ps, 2);
        assertThat(run(Queue.<Integer, Object, Object>clear(q))).containsExactly(2);
    }

    @Test
    void pubsubSlidingKeepsLatest() {
        PubSub<Integer> ps = run(PubSub.<Integer, Object>sliding(2));
        Queue<Integer, Object> q = run(PubSub.subscribe(ps));
        for (int i = 1; i <= 5; i++) PubSub.publishUnsafe(ps, i);
        assertThat(run(Queue.<Integer, Object, Object>clear(q))).containsExactly(4, 5);
    }

    @Test
    void pubsubUnsubscribeByShuttingDownSubscription() {
        PubSub<Integer> ps = PubSub.unboundedUnsafe();
        Queue<Integer, Object> a = run(PubSub.subscribe(ps));
        Queue<Integer, Object> b = run(PubSub.subscribe(ps));
        Queue.shutdownUnsafe(a);
        PubSub.publishUnsafe(ps, 1);
        assertThat(run(Queue.<Integer, Object, Object>clear(b))).containsExactly(1);
        assertThat(run(Queue.<Integer, Object, Object>size(a))).isZero();
    }

    @Test
    void pubsubShutdownEndsSubscribersAndRejectsPublish() {
        PubSub<Integer> ps = PubSub.unboundedUnsafe();
        Queue<Integer, Object> q = run(PubSub.subscribe(ps));
        assertThat(PubSub.isShutdown(ps)).isFalse();
        run(PubSub.<Integer, Object>shutdown(ps));
        assertThat(PubSub.isShutdown(ps)).isTrue();
        assertThat(PubSub.publishUnsafe(ps, 1)).isFalse();
        assertThat(Effect.runExit(Queue.take(q))).isEqualTo(Exit.fail(Queue.DONE));
    }

    @Test
    void pubsubConcurrentFanOut() throws Exception {
        PubSub<Integer> ps = PubSub.unboundedUnsafe();
        List<Queue<Integer, Object>> subs = new ArrayList<>();
        for (int i = 0; i < 5; i++) subs.add(run(PubSub.subscribe(ps)));
        List<Thread> ts = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            ts.add(Thread.ofVirtual().start(() -> {
                for (int i = 0; i < 50; i++) PubSub.publishUnsafe(ps, i);
            }));
        }
        for (Thread t : ts) t.join();
        for (Queue<Integer, Object> q : subs) assertThat(run(Queue.<Integer, Object, Object>size(q))).isEqualTo(200);
    }

    // ---- Semaphore
    @Test
    void semaphoreWithPermitReleasesAfterRun() {
        Semaphore s = run(Semaphore.<Object>make(1));
        assertThat(run(Semaphore.withPermit(s, Effect.<Integer, Object>succeed(3)))).isEqualTo(3);
        assertThat(Semaphore.availablePermits(s)).isEqualTo(1);
    }

    @Test
    void semaphoreReleasesOnFailure() {
        Semaphore s = Semaphore.makeUnsafe(1);
        Exit<Integer, String> ex = Effect.runExit(Semaphore.withPermit(s, Effect.<Integer, String>fail("no")));
        assertThat(ex).isEqualTo(Exit.fail("no"));
        assertThat(Semaphore.availablePermits(s)).isEqualTo(1);
    }

    @Test
    void semaphoreTakeAndRelease() {
        Semaphore s = Semaphore.makeUnsafe(3);
        run(Semaphore.<Object>take(s, 2));
        assertThat(Semaphore.availablePermits(s)).isEqualTo(1);
        run(Semaphore.<Object>release(s, 2));
        assertThat(Semaphore.availablePermits(s)).isEqualTo(3);
    }

    @Test
    void semaphoreLimitsConcurrency() throws Exception {
        Semaphore s = Semaphore.makeUnsafe(3);
        AtomicInteger cur = new AtomicInteger();
        AtomicInteger max = new AtomicInteger();
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ts.add(Thread.ofVirtual().start(() -> Effect.runSync(Semaphore.withPermit(s, Effect.<Void, Object>sync(() -> {
                int n = cur.incrementAndGet();
                max.accumulateAndGet(n, Math::max);
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                cur.decrementAndGet();
                return null;
            })))));
        }
        for (Thread t : ts) t.join();
        assertThat(max.get()).isLessThanOrEqualTo(3).isGreaterThan(0);
        assertThat(Semaphore.availablePermits(s)).isEqualTo(3);
    }

    @Test
    void semaphoreMutexSerialises() throws Exception {
        Semaphore s = Semaphore.makeUnsafe(1);
        int[] counter = {0};
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            ts.add(Thread.ofVirtual().start(() -> Effect.runSync(Semaphore.withPermit(s, Effect.<Void, Object>sync(() -> {
                int v = counter[0];
                Thread.yield();
                counter[0] = v + 1;
                return null;
            })))));
        }
        for (Thread t : ts) t.join();
        assertThat(counter[0]).isEqualTo(30);
    }
}
