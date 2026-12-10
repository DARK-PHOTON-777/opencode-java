package opencode.ai;

import effect4j.Clock;
import effect4j.Duration;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Option;
import effect4j.Schema;
import effect4j.Stream;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.ai.schema.Errors.TimeoutError;
import opencode.ai.schema.Errors.AIError;

/**
 * Upstream {@code generation.ts}: polling of a submitted generation until it finishes, and the progress/result event
 * stream of one.
 *
 * <p>Timeouts run the effect on a virtual thread and give up on the remaining budget (effect4j has no
 * {@code timeoutOrElse}); the deadline is read from {@link Clock#nowMillis()}, so a test clock governs the deadline check,
 * while the sleeps between polls are real.
 */
public final class Generation {
    private Generation() {}

    private static final Duration DEFAULT_POLL_INTERVAL = Duration.seconds(5);
    private static final Duration DEFAULT_POLL_TIMEOUT = Duration.minutes(10);

    /** Options of a job call by ID (status, result, cancel): the call's own API key wins over the provider's. */
    public record JobOptions(Object apiKey) {}

    /**
     * One status read of a submitted generation. {@code failed} carries the provider's failure, the same error
     * {@code result} fails with; {@code cancelled} and {@code expired} jobs will never have a result.
     */
    public sealed interface Status permits Running, Completed, Failed, Cancelled, Expired {
        String status();
    }

    /** Still running; {@code progress} is normalized 0..1 when the provider reports it. */
    public record Running(Double progress) implements Status {
        @Override
        public String status() {
            return "running";
        }
    }

    public record Completed() implements Status {
        @Override
        public String status() {
            return "completed";
        }
    }

    public record Failed(AIError error) implements Status {
        @Override
        public String status() {
            return "failed";
        }
    }

    public record Cancelled() implements Status {
        @Override
        public String status() {
            return "cancelled";
        }
    }

    public record Expired() implements Status {
        @Override
        public String status() {
            return "expired";
        }
    }

    /** A submitted generation: store {@code id} with the model to read the job later, from any process. */
    public record Job(String id) {}

    /** Route-owned operations for one generation, closed over its decoded job ID. */
    public interface Route<Response> {
        Effect<Status, AIError> status();

        Effect<Response, AIError> result();

        /** Null when the provider has no cancel call. */
        Effect<Void, AIError> cancel();
    }

    /** A generation {@code start} just submitted: its job ID, the status the submission reported, and its operations. */
    public record Started<Response>(String id, Status status, Route<Response> route) {}

    /** Poll interval and overall timeout; each may be a duration or a duration string, and both default. */
    public record Poll(Object interval, Object timeout) {}

    public record AwaitOptions(Poll poll) {}

    /** The progress event of a running generation (upstream {@code ProgressEvent}). */
    public static final Schema<Rec> ProgressEvent = Schema.struct(
            "type", Schema.tag("generation-progress"),
            "id", Schema.string(),
            "progress", Schema.optional(Schema.number()));

    /** A progress observation (upstream {@code Observation}: a {@code generation-progress} event). */
    public record Observation(String type, String id, Double progress) {
        public Observation(String id, Double progress) {
            this("generation-progress", id, progress);
        }
    }

    private static boolean isTerminal(Status status) {
        return !(status instanceof Running);
    }

    /** Poll a started generation until it reaches a terminal status, then fetch the result. Fails with a Timeout reason on deadline. */
    public static <R> Effect<R, AIError> wait(Started<R> started, AwaitOptions options) {
        Duration timeout = timeoutOf(options);
        return withinTimeout(
                Eff.fnUntraced(() -> {
                    if (!isTerminal(started.status())) pollUntilTerminal(started, options);
                    // Non-completed terminal states also go through `result` so the route can surface its failure body.
                    return Eff.await(started.route().result());
                }),
                millis(timeout),
                () -> timeoutError(started.id(), timeout));
    }

    private static <R> void pollUntilTerminal(Started<R> started, AwaitOptions options) {
        Duration interval = scheduleOf(options == null ? null : options.poll());
        while (true) {
            Status status = Eff.await(started.route().status());
            if (isTerminal(status)) return;
            sleep(millis(interval));
        }
    }

    /**
     * Progress observations of a started generation, then the expanded result. Each poll, each sleep between polls and
     * the result fetch are bounded by the time remaining until {@code poll.timeout}, so a hung request or a long interval
     * fails the stream at the deadline instead of stalling it.
     */
    public static <R, A> Stream<Object, AIError> resultEvents(
            Started<R> started, Function<R, List<A>> expand, AwaitOptions options) {
        return Stream.unwrap(Effect.sync(() -> {
            Duration timeout = timeoutOf(options);
            long deadline = Clock.nowMillis() + (long) millis(timeout);
            Effect<List<Object>, AIError> result = started.route().result().map(
                    response -> new ArrayList<Object>(expand.apply(response)));
            Stream<Object, AIError> resultStream = Stream.fromIterableEffect(
                    within(result, started.id(), timeout, deadline));
            if (isTerminal(started.status())) return resultStream;

            Duration interval = scheduleOf(options == null ? null : options.poll());
            // The first refresh is immediate; later ones are spaced, clipped to the time left before the deadline.
            Stream<Object, AIError> progress = Stream.paginateS(Boolean.TRUE, (Boolean first) -> Eff.fnUntraced(() -> {
                if (!first) {
                    long delay = Math.min((long) millis(interval), Math.max(0, deadline - Clock.nowMillis()));
                    sleep(delay);
                }
                Status status = Eff.await(within(started.route().status(), started.id(), timeout, deadline));
                if (status instanceof Running running) {
                    return new Stream.Page<Object, Boolean>(
                            List.of(new Observation(started.id(), running.progress())), Option.some(false));
                }
                return new Stream.Page<Object, Boolean>(List.of(), Option.none());
            }));
            return Stream.concat(progress, resultStream);
        }));
    }

    private static Duration timeoutOf(AwaitOptions options) {
        Object timeout = options == null || options.poll() == null ? null : options.poll().timeout();
        return timeout == null ? DEFAULT_POLL_TIMEOUT : Duration.fromInputUnsafe(timeout);
    }

    private static Duration scheduleOf(Poll poll) {
        Object interval = poll == null ? null : poll.interval();
        return interval == null ? DEFAULT_POLL_INTERVAL : Duration.fromInputUnsafe(interval);
    }

    /** Milliseconds of a duration, rounded up (upstream {@code Math.ceil(Duration.toMillis(timeout))}). */
    private static double millis(Duration duration) {
        return Math.ceil(Duration.toNanos(duration) / 1e6);
    }

    /**
     * Run {@code effect} within the time left until {@code deadline}. Fails before starting once the deadline has passed:
     * a fast request could otherwise win the zero-budget race and schedule another zero-delay poll.
     */
    private static <A> Effect<A, AIError> within(Effect<A, AIError> effect, String id, Duration timeout, long deadline) {
        return ctx -> {
            long now = Clock.nowMillis();
            if (now >= deadline) return Exit.fail(timeoutError(id, timeout));
            return withinTimeout(effect, deadline - now, () -> timeoutError(id, timeout)).runExit(ctx);
        };
    }

    /** Runs {@code effect} on a virtual thread, failing with {@code onTimeout} when {@code millis} pass first. */
    private static <A> Effect<A, AIError> withinTimeout(Effect<A, AIError> effect, double millis,
                                                        Supplier<AIError> onTimeout) {
        return ctx -> {
            ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                Future<Exit<A, AIError>> future = executor.submit(() -> Eff.withContext(ctx, () -> effect.runExit(ctx)));
                return future.get((long) Math.max(0, millis), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                return Exit.fail(onTimeout.get());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Exit.interrupt();
            } catch (ExecutionException failure) {
                return Exit.die(failure.getCause());
            } finally {
                executor.shutdownNow();
            }
        };
    }

    private static void sleep(double millis) {
        try {
            Thread.sleep((long) Math.max(0, millis));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Eff.Failed(timeoutError("sleep", Duration.millis(millis)));
        }
    }

    private static AIError timeoutError(String id, Duration timeout) {
        return new AIError(new TimeoutError(
                "Generation " + id + " did not finish within " + (long) millis(timeout) + " ms",
                null, null, null, (long) Math.min(Long.MAX_VALUE, Math.max(0, millis(timeout)))));
    }
}
