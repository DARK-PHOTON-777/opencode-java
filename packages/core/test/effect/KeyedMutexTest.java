package opencode.core.effect;

import static effect4j.test.Expect.*;

import effect4j.Deferred;
import java.time.Duration;
import effect4j.Effect;
import effect4j.Fiber;
import effect4j.test.T;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KeyedMutexTest {
    private static <A> A await(Effect<A, ?> e) {
        return effect4j.Eff.await((Effect<A, Object>) e);
    }

    private static void yieldNow() {
        await(Effect.sleep(Duration.ofMillis(30)));
    }

    private static Effect<Void, Object> holder(Deferred<Void, Object> started, Deferred<Void, Object> release) {
        return Effect.<Void, Object>fn(() -> {
            await(Deferred.<Void, Object, Object>succeed(started, null));
            await(Deferred.<Void, Object, Object>await(release));
            return null;
        });
    }

    @Test
    @DisplayName("serializes effects with the same key")
    void serializes() {
        T.live(() -> {
            KeyedMutex.Mutex<String> mutex = await(KeyedMutex.<String, Object>make());
            Deferred<Void, Object> firstStarted = await(Deferred.<Void, Object, Object>make());
            Deferred<Void, Object> releaseFirst = await(Deferred.<Void, Object, Object>make());
            Deferred<Void, Object> secondStarted = await(Deferred.<Void, Object, Object>make());

            Fiber<Void, Object> first = await(Effect.<Void, Object, Object>fork(
                    mutex.withLock("shared").apply(holder(firstStarted, releaseFirst))));
            await(Deferred.<Void, Object, Object>await(firstStarted));
            Fiber<Boolean, Object> second = await(Effect.<Boolean, Object, Object>fork(mutex.withLock("shared")
                    .apply(Deferred.<Void, Object, Object>succeed(secondStarted, null))));
            yieldNow();
            expect(await(Deferred.<Void, Object, Object>isDone(secondStarted))).toBe(false);

            await(Deferred.<Void, Object, Object>succeed(releaseFirst, null));
            await(Fiber.<Void, Object, Object>join(first));
            await(Fiber.<Boolean, Object, Object>join(second));
            expect(await(mutex.<Object>size())).toBe(0);
            return null;
        });
    }

    @Test
    @DisplayName("allows different keys to proceed independently")
    void independentKeys() {
        T.live(() -> {
            KeyedMutex.Mutex<String> mutex = await(KeyedMutex.<String, Object>make());
            Deferred<Void, Object> firstStarted = await(Deferred.<Void, Object, Object>make());
            Deferred<Void, Object> releaseFirst = await(Deferred.<Void, Object, Object>make());
            Deferred<Void, Object> secondFinished = await(Deferred.<Void, Object, Object>make());

            Fiber<Void, Object> first = await(Effect.<Void, Object, Object>fork(
                    mutex.withLock("first").apply(holder(firstStarted, releaseFirst))));
            await(Deferred.<Void, Object, Object>await(firstStarted));
            await(mutex.withLock("second").apply(Deferred.<Void, Object, Object>succeed(secondFinished, null)));
            expect(await(Deferred.<Void, Object, Object>isDone(secondFinished))).toBe(true);

            await(Deferred.<Void, Object, Object>succeed(releaseFirst, null));
            await(Fiber.<Void, Object, Object>join(first));
            expect(await(mutex.<Object>size())).toBe(0);
            return null;
        });
    }

    @Test
    @DisplayName("removes an interrupted waiter without dropping the holder lock")
    void interruptedWaiter() {
        T.live(() -> {
            KeyedMutex.Mutex<String> mutex = await(KeyedMutex.<String, Object>make());
            Deferred<Void, Object> firstStarted = await(Deferred.<Void, Object, Object>make());
            Deferred<Void, Object> releaseFirst = await(Deferred.<Void, Object, Object>make());

            Fiber<Void, Object> first = await(Effect.<Void, Object, Object>fork(
                    mutex.withLock("shared").apply(holder(firstStarted, releaseFirst))));
            await(Deferred.<Void, Object, Object>await(firstStarted));
            Fiber<Void, Object> interrupted = await(Effect.<Void, Object, Object>fork(
                    mutex.withLock("shared").apply(Effect.<Object>void_())));
            yieldNow();
            await(Fiber.<Void, Object, Object>interrupt(interrupted));
            expect(await(mutex.<Object>size())).toBe(1);

            await(Deferred.<Void, Object, Object>succeed(releaseFirst, null));
            await(Fiber.<Void, Object, Object>join(first));
            expect(await(mutex.<Object>size())).toBe(0);
            return null;
        });
    }
}
