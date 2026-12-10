package opencode.ai;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.Stream;
import effect4j.test.T;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import opencode.ai.Generation.AwaitOptions;
import opencode.ai.Generation.Completed;
import opencode.ai.Generation.Failed;
import opencode.ai.Generation.Observation;
import opencode.ai.Generation.Poll;
import opencode.ai.Generation.Route;
import opencode.ai.Generation.Running;
import opencode.ai.Generation.Started;
import opencode.ai.Generation.Status;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Errors.TimeoutError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Upstream {@code packages/ai/test/generation.test.ts}: {@code describe("generation polling")}, seven {@code it.effect}s. */
@DisplayName("generation polling")
class GenerationTest {

    /** The failure a failed job reports, the same error {@code result} fails with. */
    private static final AIError JOB_FAILED = new AIError(new InvalidProviderOutputError(
            "Generation ended failed", null, null, null, null, null));

    /** A scripted route: its status advances through {@code statuses} on every poll; {@code polls} counts them. */
    record Scripted(Route<String> route, AtomicInteger polls) {}

    /** In-memory generation route whose status advances through {@code statuses} on every poll. */
    static Scripted scriptedRoute(List<String> statuses, String result) {
        AtomicInteger polls = new AtomicInteger(0);
        // `count` is the number of polls so far; the first poll observes `statuses[0]`.
        java.util.function.IntFunction<Status> status = count -> {
            String current = statuses.get(Math.min(Math.max(count - 1, 0), statuses.size() - 1));
            if (current.equals("failed")) return new Failed(JOB_FAILED);
            if (current.equals("completed")) return new Completed();
            if (current.equals("cancelled")) return new Generation.Cancelled();
            if (current.equals("expired")) return new Generation.Expired();
            return new Running((double) count / statuses.size());
        };
        Route<String> route = new Route<>() {
            @Override
            public Effect<Status, AIError> status() {
                return Effect.sync(() -> status.apply(polls.incrementAndGet()));
            }

            @Override
            public Effect<String, AIError> result() {
                return Effect.suspend(() -> {
                    Status current = status.apply(polls.get());
                    if (current instanceof Completed) return Effect.succeed(result);
                    if (current instanceof Failed failed) return Effect.fail(failed.error());
                    return Effect.fail(new AIError(new InvalidProviderOutputError(
                            "Generation ended " + current.status(), null, null, null, null, null)));
                });
            }

            @Override
            public Effect<Void, AIError> cancel() {
                return null;
            }
        };
        return new Scripted(route, polls);
    }

    private static final Running RUNNING = new Running(null);

    private static AwaitOptions poll(String interval, String timeout) {
        return new AwaitOptions(new Poll(interval, timeout));
    }

    @Test
    @DisplayName("polls running → completed and returns the result")
    void pollsRunningToCompleted() {
        Scripted scripted = scriptedRoute(List.of("running", "running", "completed"), "done");
        String result = T.run(Generation.wait(new Started<>("gen_1", RUNNING, scripted.route()),
                poll("1 second", null)));
        expect(result).toBe("done");
        expect(scripted.polls().get()).toBe(3);
    }

    @Test
    @DisplayName("reads the result without polling when the submission already finished")
    void readsResultWithoutPolling() {
        Scripted scripted = scriptedRoute(List.of("completed"), "done");
        scripted.polls().set(1);
        expect(T.run(Generation.wait(new Started<>("gen_1", new Completed(), scripted.route()), null))).toBe("done");
        expect(scripted.polls().get()).toBe(1);
    }

    @Test
    @DisplayName("fails with a Timeout reason when the generation never finishes")
    void failsWithTimeoutReason() {
        Scripted scripted = scriptedRoute(List.of("running"), "never");
        Started<String> started = new Started<>("gen_1", RUNNING, scripted.route());

        AIError error = T.fail(Generation.wait(started, poll("1 second", "5 seconds")));

        expect(error).toBeInstanceOf(AIError.class);
        expect(error.reason() instanceof TimeoutError).toBeTrue();
        expect(((TimeoutError) error.reason()).timeoutMs()).toBe(5000L);
        expect(error.getMessage()).toContain("gen_1");
        expect(scripted.polls().get()).toBeGreaterThan(1);

        AIError subMilliError = T.fail(Generation.wait(started, poll("1 second", "500 micros")));
        expect(subMilliError.reason() instanceof TimeoutError).toBeTrue();
        expect(((TimeoutError) subMilliError.reason()).timeoutMs()).toBe(1L);
    }

    @Test
    @DisplayName("fails an event stream at the deadline even when a status poll hangs")
    void failsStreamAtDeadlineWhenPollHangs() {
        Route<String> route = new Route<>() {
            @Override
            public Effect<Status, AIError> status() {
                return Effect.sync(() -> {
                    try {
                        Thread.sleep(Long.MAX_VALUE);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                });
            }

            @Override
            public Effect<String, AIError> result() {
                return Effect.succeed("never");
            }

            @Override
            public Effect<Void, AIError> cancel() {
                return null;
            }
        };
        AIError error = T.fail(Stream.runCollect(Generation.resultEvents(
                new Started<>("gen_1", RUNNING, route), (String result) -> List.of(result),
                poll("1 second", "5 seconds"))));
        expect(error.reason() instanceof TimeoutError).toBeTrue();
    }

    @Test
    @DisplayName("fails an event stream at the deadline when the poll interval is longer than the timeout")
    void failsStreamAtDeadlineWhenIntervalExceedsTimeout() throws Exception {
        Scripted scripted = scriptedRoute(List.of("running"), "never");
        CompletableFuture<AIError> fiber = CompletableFuture.supplyAsync(() -> T.fail(Stream.runCollect(
                Generation.resultEvents(new Started<>("gen_1", RUNNING, scripted.route()),
                        (String result) -> List.of(result), poll("30 seconds", "10 seconds")))));
        // Real time stands in for TestClock: at 9 seconds the stream is still waiting on its 30 second sleep.
        Thread.sleep(9_000);
        expect(fiber.isDone()).toBeFalse();
        AIError error = fiber.get(5, TimeUnit.SECONDS);

        expect(error.reason() instanceof TimeoutError).toBeTrue();
        expect(scripted.polls().get()).toBe(1);
    }

    @Test
    @DisplayName("surfaces the route failure body for failed generations")
    void surfacesRouteFailureBody() {
        Scripted scripted = scriptedRoute(List.of("running", "failed"), "unused");
        AIError error = T.fail(Generation.wait(new Started<>("gen_1", RUNNING, scripted.route()),
                poll("1 second", null)));

        expect(error.reason() instanceof InvalidProviderOutputError).toBeTrue();
        expect(error.getMessage()).toContain("Generation ended failed");
    }

    @Test
    @DisplayName("streams a progress event per running poll, then the expanded result")
    void streamsProgressThenResult() {
        Scripted scripted = scriptedRoute(List.of("running", "running", "completed"), "done");
        List<Object> events = T.run(Stream.runCollect(Generation.resultEvents(
                new Started<>("gen_1", RUNNING, scripted.route()), (String result) -> List.of(result),
                poll("1 second", null))));

        expect(events).toEqual(List.of(
                new Observation("gen_1", 1.0 / 3),
                new Observation("gen_1", 2.0 / 3),
                "done"));
    }
}
