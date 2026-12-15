package opencode.core;

import effect4j.Cause;
import effect4j.Clock;
import effect4j.Context;
import effect4j.Deferred;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Scope;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.core.job.JobList;
import opencode.core.job.Recovery;
import opencode.core.job.Sql;
import opencode.schema.SessionMessage;

/**
 * Upstream {@code core/src/job.ts} ({@code export * as Job}): one scoped, process-local registry for background work,
 * backed by the durable {@code job} table ({@link Sql.Store}) until its completion notification is admitted.
 *
 * <p>Stand-ins for ports not yet made: {@link Sql.Store} replaces drizzle {@code Database} (see {@link Sql.Memory});
 * {@link Bus} replaces {@code Bus.Service} (optional, null = none); the session-inbox and session tables are the
 * {@link Sql.Memory} hooks. {@code Job.make} takes the database, bus and owning scope explicitly, instead of the
 * {@code Effect} layer; {@code Job.node} (global node) is not ported.
 *
 * <p>Effects are direct-style: each {@link Service} method returns an {@code Effect} whose body runs on the calling
 * fiber. Shared state is guarded by one lock: the upstream {@code SynchronizedRef} modifications are plain Java inside
 * it, and anything that must not run under the lock (settling Deferreds, closing scopes, updates) runs after it.
 */
public final class Job {
    private Job() {}

    /** Upstream {@code BlockingParent}: a session-wide background request releases the outer blocker. */
    public static final Context.Reference<String> BlockingParent =
            Context.Reference.of("@opencode/Job/BlockingParent", String.class, () -> null);

    /** Context tag for the registry (upstream {@code Job.Service}). */
    public static final Context.Service<Service> SERVICE = Context.Service.of("@opencode/Job", Service.class);

    public static final String RUNNING = "running";
    public static final String COMPLETED = "completed";
    public static final String ERROR = "error";
    public static final String CANCELLED = "cancelled";

    static final int COMPLETED_LIMIT = 25;

    /** Upstream {@code Event.Updated} is published through this sink (null = no bus). */
    public interface Bus {
        void publish(String type, Object payload);
    }

    /** Upstream {@code Background} (a durable outbox row, as {@code pendingBackground} lists it). */
    public record Background(String id, String notificationID, Recovery recovery, String status, String output,
            String error) {}

    /** Upstream {@code SubagentReportState}: {@code mode: "none"} or {@code mode: "background"}. */
    public sealed interface SubagentReportState permits SubagentReportState.None, SubagentReportState.Reported {
        /** Upstream {@code { mode: "none" }}. */
        record None() implements SubagentReportState {}

        /** Upstream {@code { mode: "background", ... }}. */
        record Reported(String notificationID, Recovery.Subagent recovery, long startedAt)
                implements SubagentReportState {}
    }

    /** Upstream {@code SubagentOutboxReport}. */
    public record SubagentOutboxReport(String notificationID, Recovery.Subagent recovery, String status, String output,
            String error, Long startedAt) {}

    /**
     * Upstream {@code Info}: a live job's snapshot. Mutable inside the registry (every change is made on a copy and
     * then stored); callers receive {@link #copy()} snapshots.
     */
    public static final class Info {
        public String id;
        public String type;
        public String title;
        public String status;
        public long started_at;
        public Long completed_at;
        public String output;
        public String error;
        public Map<String, Object> metadata;
        public String notificationID;
        /** Upstream {@code quiet?: true}: cancelled with {@code quiet}. Null when not quiet. */
        public Boolean quiet;

        public Info copy() {
            Info c = new Info();
            c.id = id;
            c.type = type;
            c.title = title;
            c.status = status;
            c.started_at = started_at;
            c.completed_at = completed_at;
            c.output = output;
            c.error = error;
            c.metadata = metadata == null ? null : new LinkedHashMap<>(metadata);
            c.notificationID = notificationID;
            c.quiet = quiet;
            return c;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Info i)) return false;
            return started_at == i.started_at && Objects.equals(id, i.id) && Objects.equals(type, i.type)
                    && Objects.equals(title, i.title) && Objects.equals(status, i.status)
                    && Objects.equals(completed_at, i.completed_at) && Objects.equals(output, i.output)
                    && Objects.equals(error, i.error) && Objects.equals(metadata, i.metadata)
                    && Objects.equals(notificationID, i.notificationID) && Objects.equals(quiet, i.quiet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, type, title, status, started_at, completed_at, output, error, metadata,
                    notificationID, quiet);
        }

        @Override
        public String toString() {
            return "Job.Info[id=" + id + ", type=" + type + ", status=" + status + "]";
        }
    }

    /** Upstream {@code StartInput}. Fluent: {@code StartInput.of(id, type, run).background(true)...}. */
    public static final class StartInput {
        public final String id;
        public final String type;
        public final Effect<String, Object> run;
        public String title;
        public Map<String, Object> metadata;
        public Recovery recovery;
        public String notificationID;
        public boolean background;
        /** Runs when the job is cancelled, before its work is interrupted. Null when absent. */
        public Effect<Void, Void> cancel;

        private StartInput(String id, String type, Effect<String, Object> run) {
            this.id = id;
            this.type = type;
            this.run = run;
        }

        public static StartInput of(String id, String type, Effect<String, Object> run) {
            return new StartInput(id, type, run);
        }

        public StartInput title(String v) {
            this.title = v;
            return this;
        }

        public StartInput metadata(Map<String, Object> v) {
            this.metadata = v;
            return this;
        }

        public StartInput recovery(Recovery v) {
            this.recovery = v;
            return this;
        }

        public StartInput notificationID(String v) {
            this.notificationID = v;
            return this;
        }

        public StartInput background(boolean v) {
            this.background = v;
            return this;
        }

        public StartInput cancel(Effect<Void, Void> v) {
            this.cancel = v;
            return this;
        }
    }

    /** Upstream {@code WaitInput}: {@code timeoutMillis} is null when absent. */
    public record WaitInput(String id, Long timeoutMillis) {
        public static WaitInput of(String id) {
            return new WaitInput(id, null);
        }
    }

    /** Upstream {@code WaitResult}: {@code info} is null when the job is unknown. */
    public record WaitResult(Info info, boolean timedOut) {}

    /** Upstream {@code BlockInput}. */
    public record BlockInput(String id, String sessionID) {}

    /** Upstream {@code BlockResult}: {@code type} is {@code "finished"} or {@code "backgrounded"}. */
    public record BlockResult(String type, Info info) {}

    /** Upstream {@code BackgroundAllInput}: {@code type} is null when absent. */
    public record BackgroundAllInput(String sessionID, String type) {}

    /** Upstream {@code Interface}. Absent results are null, as {@code undefined} is in the TypeScript. */
    public interface Service {
        Effect<Info, Void> get(String id);

        Effect<Info, Void> start(StartInput input);

        Effect<WaitResult, Void> wait(WaitInput input);

        /** Null when the job is unknown. */
        Effect<BlockResult, Void> block(BlockInput input);

        Effect<Info, Void> background(String id);

        Effect<List<Info>, Void> backgroundAll(BackgroundAllInput input);

        default Effect<Info, Void> cancel(String id) {
            return cancel(id, false);
        }

        /** With {@code quiet}, no completion notice follows and the job's outbox row is removed. */
        Effect<Info, Void> cancel(String id, boolean quiet);

        default Effect<List<Info>, Void> cancelSession(String sessionID) {
            return cancelSession(sessionID, false);
        }

        /** With {@code quiet}, like a quiet {@code cancel} for each job. */
        Effect<List<Info>, Void> cancelSession(String sessionID, boolean quiet);

        Effect<List<Background>, Void> pendingBackground();

        Effect<List<Recovery>, Void> runningBackground();

        Effect<List<opencode.schema.Job.Info>, Void> backgroundJobs();

        Effect<Void, Void> completeBackground(String notificationID, String wakeParent);

        default Effect<Void, Void> completeBackground(String notificationID) {
            return completeBackground(notificationID, null);
        }

        /** Whether an explicit caller cancellation stopped this job (not shutdown teardown). */
        Effect<Boolean, Void> isCancelled(String id);

        /** Upstream {@code { generation, running }}, or null when the job is unknown. */
        Effect<Generation, Void> currentGeneration(String id);

        Effect<SubagentReportState, Void> prepareSubagentReport(String id, Long boundGeneration);

        default Effect<SubagentReportState, Void> prepareSubagentReport(String id) {
            return prepareSubagentReport(id, null);
        }

        Effect<Void, Void> recordSubagentReport(SubagentOutboxReport report);

        Effect<Void, Void> deleteBackgroundRow(String notificationID);
    }

    /** Upstream {@code { generation: number; running: boolean }}. */
    public record Generation(long generation, boolean running) {}

    /**
     * Test hook (not upstream): the sessions currently blocking {@code id}, empty when the job is unknown or unblocked.
     * Upstream's forked {@code block} fibers register before a following {@code backgroundAll} synchronously; with
     * virtual threads the test waits on this instead.
     */
    public static java.util.Set<String> blockingSessions(Service service, String id) {
        if (!(service instanceof Registry registry)) return java.util.Set.of();
        Active job = registry.jobs.get().get(id);
        return job == null ? java.util.Set.of() : java.util.Set.copyOf(job.blockingSessions.keySet());
    }

    /**
     * Makes one scoped, process-local registry. The owning {@code scope} is forked for every job, so closing it
     * interrupts the work without settling it.
     */
    public static Service make(Sql.Store db, Bus bus, Scope scope) {
        return new Registry(db, bus, scope);
    }

    // ------------------------------------------------------------------ internal state

    /** Upstream {@code Active}. Mutable; the registry replaces it by a {@link #copy()} for every change. */
    private static final class Active implements JobList.Live {
        Info info;
        final Deferred<Info, Void> done;
        final Deferred<Info, Void> backgrounded;
        final Scope.Closeable scope;
        final long generation;
        Map<String, Integer> blockingSessions = new LinkedHashMap<>();
        boolean isBackgrounded;
        boolean settling;
        boolean consumed;
        boolean reported;
        boolean cancelledByCaller;
        Recovery recovery;
        Effect<Void, Void> cancel;

        Active(Info info, Deferred<Info, Void> done, Deferred<Info, Void> backgrounded, Scope.Closeable scope,
                long generation) {
            this.info = info;
            this.done = done;
            this.backgrounded = backgrounded;
            this.scope = scope;
            this.generation = generation;
        }

        Active copy() {
            Active c = new Active(info, done, backgrounded, scope, generation);
            c.blockingSessions = new LinkedHashMap<>(blockingSessions);
            c.isBackgrounded = isBackgrounded;
            c.settling = settling;
            c.consumed = consumed;
            c.reported = reported;
            c.cancelledByCaller = cancelledByCaller;
            c.recovery = recovery;
            c.cancel = cancel;
            return c;
        }

        @Override
        public Info info() {
            return info;
        }

        @Override
        public boolean isBackgrounded() {
            return isBackgrounded;
        }

        @Override
        public boolean consumed() {
            return consumed;
        }

        @Override
        public boolean settling() {
            return settling;
        }

        @Override
        public Recovery recovery() {
            return recovery;
        }
    }

    /** Result of a read-modify-write on the registry: what to report, and the new map. */
    private record Step<R, T>(R out, T next) {}

    /** A lock-guarded value (upstream {@code SynchronizedRef}). {@code f} runs under the lock; its result is stored. */
    private static final class Sync<T> {
        private final ReentrantLock lock = new ReentrantLock();
        private T value;

        Sync(T value) {
            this.value = value;
        }

        T get() {
            lock.lock();
            try {
                return value;
            } finally {
                lock.unlock();
            }
        }

        <R> R modify(Function<T, Step<R, T>> f) {
            lock.lock();
            try {
                Step<R, T> step = f.apply(value);
                value = step.next();
                return step.out();
            } finally {
                lock.unlock();
            }
        }
    }

    private record StartResult(Info info, Active job) {}

    private record BlockStart(String type, Info info, Scope.Closeable generation, Deferred<Info, Void> done,
            Deferred<Info, Void> backgrounded) {}

    private record BackgroundResult(Info info, Deferred<Info, Void> backgrounded, opencode.schema.Job.Info moved) {}

    private record CancelResult(Info info, Deferred<Info, Void> done, Scope.Closeable scope, Effect<Void, Void> cancel,
            opencode.schema.Job.Info listed) {}

    private record Finish(Info info, Deferred<Info, Void> done, Scope.Closeable scope) {}

    // ------------------------------------------------------------------ pure helpers

    static Info snapshot(Active job) {
        return job.info.copy();
    }

    static String ownerSessionID(Recovery recovery) {
        return recovery instanceof Recovery.Subagent s ? s.parentSessionID() : sessionOf(recovery);
    }

    private static String sessionOf(Recovery recovery) {
        return switch (recovery) {
            case Recovery.CodeMode r -> r.sessionID();
            case Recovery.Shell r -> r.sessionID();
            case Recovery.Image r -> r.sessionID();
            case Recovery.Video r -> r.sessionID();
            case Recovery.Subagent r -> r.parentSessionID();
        };
    }

    static String recoveryTitle(Active job, Recovery recovery) {
        if (job.info.title != null) return job.info.title;
        return switch (recovery) {
            case Recovery.Shell r -> r.command();
            case Recovery.Subagent r -> r.description();
            case Recovery.CodeMode r -> "Code Mode script";
            case Recovery.Image r -> r.path();
            case Recovery.Video r -> r.path();
        };
    }

    static boolean matchesSession(Active job, String sessionID) {
        if (job.info.metadata != null && sessionID.equals(job.info.metadata.get("sessionID"))) return true;
        if (job.blockingSessions.containsKey(sessionID)) return true;
        if (job.recovery == null) return false;
        if (job.recovery instanceof Recovery.Subagent s) {
            return sessionID.equals(s.parentSessionID()) || sessionID.equals(s.childSessionID());
        }
        return sessionID.equals(sessionOf(job.recovery));
    }

    static Map<String, Integer> incrementSession(Map<String, Integer> input, String sessionID) {
        Map<String, Integer> next = new LinkedHashMap<>(input);
        next.put(sessionID, input.getOrDefault(sessionID, 0) + 1);
        return next;
    }

    static Map<String, Integer> decrementSession(Map<String, Integer> input, String sessionID) {
        Integer count = input.get(sessionID);
        if (count == null) return input;
        Map<String, Integer> next = new LinkedHashMap<>(input);
        if (count <= 1) next.remove(sessionID);
        else next.put(sessionID, count - 1);
        return next;
    }

    /** Upstream {@code errorText}: the messages of the failures and defects, each cause chain joined by "Caused by". */
    static String errorText(Cause<?> cause) {
        List<String> lines = new ArrayList<>();
        for (Cause.Reason<?> reason : cause.reasons()) {
            if (reason instanceof Cause.Fail<?> f) lines.add(renderError(f.error()));
            else if (reason instanceof Cause.Die<?> d) lines.add(renderError(d.defect()));
        }
        String text = String.join("\n", lines);
        return text.isEmpty() ? "Unknown error" : text;
    }

    private static String renderError(Object error) {
        if (!(error instanceof Throwable t)) return error instanceof String s ? s : json(error);
        String message = t.getMessage() == null || t.getMessage().isEmpty() ? t.getClass().getSimpleName()
                : t.getMessage();
        if (!(t.getCause() instanceof Throwable)) return message;
        String detail = renderError(t.getCause());
        return detail.equals(message) || detail.startsWith(message + "\n") ? detail
                : message + "\nCaused by: " + detail;
    }

    /** Minimal JSON for non-Error defects (upstream {@code JSON.stringify}). */
    static String json(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        if (v instanceof Map<?, ?> m) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> e : m.entrySet()) parts.add(json(String.valueOf(e.getKey())) + ":" + json(e.getValue()));
            return "{" + String.join(",", parts) + "}";
        }
        if (v instanceof Collection<?> c) {
            List<String> parts = new ArrayList<>();
            for (Object o : c) parts.add(json(o));
            return "[" + String.join(",", parts) + "]";
        }
        return json(String.valueOf(v));
    }

    /** The cause an exit carries: a failure, a defect, a combined cause, or an interrupt. Null on success. */
    static Cause<Object> causeOf(Exit<?, ?> exit) {
        return switch (exit) {
            case Exit.Success<?, ?> s -> null;
            case Exit.Failure<?, ?> f -> Cause.fail(f.error());
            case Exit.Die<?, ?> d -> {
                if (d.defect() instanceof Exit.CauseException ce) yield castCause(ce.cause());
                if (isInterrupted(d.defect())) yield Cause.interrupt();
                yield Cause.die(d.defect());
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static Cause<Object> castCause(Cause<?> c) {
        return (Cause<Object>) c;
    }

    /**
     * A fiber interrupt reaches the body either as {@link Fiber.Interrupted} or, when it was blocked in a wait, as the
     * {@link InterruptedException} that wait raised (wrapped in a RuntimeException by effect4j).
     */
    static boolean isInterrupted(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof Fiber.Interrupted || c instanceof InterruptedException) return true;
        }
        return false;
    }

    /** Races the effects and returns the first to succeed; the others are interrupted (upstream {@code raceFirst}). */
    static <A> A raceFirst(List<Effect<A, Void>> effects) {
        Deferred<A, Void> winner = Deferred.makeUnsafe();
        List<Fiber<Void, Void>> fibers = new ArrayList<>();
        for (Effect<A, Void> effect : effects) {
            Effect<Void, Void> body = Eff.fn(() -> {
                A value = Eff.await(effect);
                Eff.await(Deferred.succeed(winner, value));
                return null;
            });
            fibers.add(Eff.await(Effect.fork(body)));
        }
        A value = Eff.await(Deferred.await(winner));
        for (Fiber<Void, Void> fiber : fibers) Eff.await(Fiber.interrupt(fiber));
        return value;
    }

    /** Upstream {@code Effect.timeoutOption}: the value if {@code done} settles within the timeout, else empty. */
    static Optional<Info> timeoutOption(Deferred<Info, Void> done, long millis) {
        return raceFirst(List.of(
                Eff.<Optional<Info>, Void>fn(() -> Optional.of(Eff.await(Deferred.await(done)))),
                Eff.<Optional<Info>, Void>fn(() -> {
                    Eff.await(Effect.<Void>sleep(Duration.ofMillis(millis)));
                    return Optional.empty();
                })));
    }

    private static void succeed(Deferred<Info, Void> d, Info info) {
        Eff.await(Deferred.succeed(d, info));
    }

    private static <S> Step<Void, S> keep(S s) {
        return new Step<>(null, s);
    }

    // ------------------------------------------------------------------ registry

    private static final class Registry implements Service {
        private final Sql.Store db;
        private final Bus bus;
        private final Scope scope;
        private final Sync<Map<String, Active>> jobs = new Sync<>(new LinkedHashMap<>());
        private long generations;

        Registry(Sql.Store db, Bus bus, Scope scope) {
            this.db = db;
            this.bus = bus;
            this.scope = scope;
        }

        // Clients follow listed jobs through this instead of polling the list.
        private void updated(opencode.schema.Job.Info listed) {
            if (bus != null && listed != null) bus.publish(opencode.schema.Job.EVENT_UPDATED,
                    new opencode.schema.Job.Updated(listed));
        }

        private static opencode.schema.Job.Info listed(Info info, Recovery recovery) {
            return recovery == null ? null : JobList.item(info, recovery);
        }

        private void consume(String id, Scope.Closeable generation) {
            jobs.modify(map -> {
                Active job = map.get(id);
                if (job == null || job.scope != generation || RUNNING.equals(job.info.status) || job.consumed) {
                    return keep(map);
                }
                Map<String, Active> next = new LinkedHashMap<>(map);
                // Order history by first consumption, not by start time or subsequent reads.
                next.remove(id);
                next.put(id, withConsumed(job));
                List<String> completed = new ArrayList<>();
                for (Map.Entry<String, Active> e : next.entrySet()) {
                    if (e.getValue().consumed && e.getValue().info.notificationID == null) completed.add(e.getKey());
                }
                for (String drop : completed.subList(0, Math.max(0, completed.size() - COMPLETED_LIMIT))) {
                    next.remove(drop);
                }
                return new Step<>(null, next);
            });
        }

        private static Active withConsumed(Active job) {
            Active c = job.copy();
            c.consumed = true;
            return c;
        }

        // Pure SQL: recordSubagentReport and settlement upsert the row directly.
        private void persistBackground(Active job) {
            if (job.recovery == null || job.info.notificationID == null) return;
            long now = Clock.nowMillis();
            db.upsert(new Sql.Row(job.info.notificationID, job.info.id, ownerSessionID(job.recovery),
                    job.recovery instanceof Recovery.Subagent s ? s.childSessionID() : null, kindOf(job.recovery),
                    recoveryTitle(job, job.recovery), job.info.status, job.info.output, job.info.error, job.recovery,
                    job.info.started_at, now));
        }

        private static String kindOf(Recovery recovery) {
            return recovery.kind();
        }

        private void settle(String id, Active active, Exit<String, Object> exit) {
            long completedAt = Clock.nowMillis();
            Cause<Object> cause = causeOf(exit);
            String status = cause == null ? COMPLETED : cause.hasInterruptsOnly() ? CANCELLED : ERROR;
            String output = exit instanceof Exit.Success<String, Object> s ? s.value() : null;
            String error = cause == null ? null : errorText(cause);
            Finish result = jobs.modify(map -> {
                Active job = map.get(id);
                // Teardown (this registry closing) is not a terminal outcome: leave the job and its durable row
                // running for the next server. A cancel has already settled the job as cancelled.
                if (CANCELLED.equals(status) && active.scope.isClosed()) return new Step<>(new Finish(null, null, null), map);
                if (job == null || job.scope != active.scope) {
                    return new Step<>(new Finish(snapshot(terminal(active, status, completedAt, output, error)),
                            active.done, active.scope), map);
                }
                if (!RUNNING.equals(job.info.status)) return new Step<>(new Finish(snapshot(job), null, null), map);
                Active next = terminal(job, status, completedAt, output, error);
                if (job.consumed) {
                    Map<String, Active> remaining = new LinkedHashMap<>(map);
                    remaining.remove(id);
                    return new Step<>(new Finish(snapshot(next), job.done, job.scope), remaining);
                }
                // A consumed job's notification row is gone; persisting would resurrect it. A settling generation's
                // row belongs to the settlement commit, so leave it alone.
                if (!CANCELLED.equals(status) && !job.settling) persistBackground(next);
                Map<String, Active> nextMap = new LinkedHashMap<>(map);
                nextMap.put(id, next);
                return new Step<>(new Finish(snapshot(next), job.done, job.scope), nextMap);
            });
            if (result.info() != null && result.done() != null) succeed(result.done(), result.info());
            if (result.done() != null && result.info() != null) updated(listed(result.info(), active.recovery));
            if (result.scope() != null) {
                Eff.await(Effect.forkIn(Scope.close(result.scope(), Exit.void_()), scope));
            }
        }

        private static Active terminal(Active job, String status, long completedAt, String output, String error) {
            Active next = job.copy();
            next.blockingSessions = new LinkedHashMap<>();
            Info info = job.info.copy();
            info.status = status;
            info.completed_at = completedAt;
            if (output != null) info.output = output;
            if (error != null) info.error = error;
            next.info = info;
            return next;
        }

        @Override
        public Effect<Info, Void> get(String id) {
            return Eff.fn(() -> {
                Active job = jobs.get().get(id);
                return job == null ? null : snapshot(job);
            });
        }

        @Override
        public Effect<Info, Void> start(StartInput input) {
            return Effect.uninterruptible(Eff.<Info, Void>fn(() -> {
                long startedAt = Clock.nowMillis();
                Deferred<Info, Void> done = Deferred.makeUnsafe();
                Deferred<Info, Void> backgrounded = Deferred.makeUnsafe();
                StartResult result = jobs.modify(map -> {
                    Active existing = map.get(input.id);
                    // A settling generation is already reporting; new work starts a fresh generation.
                    if (existing != null && RUNNING.equals(existing.info.status) && !existing.settling) {
                        return new Step<>(new StartResult(snapshot(existing), null), map);
                    }
                    Scope.Closeable forked = scope.forkUnsafe();
                    // Closing the registry interrupts the work without settling it; interrupt its observers too.
                    forked.addFinalizerUnsafe(x -> Deferred.<Info, Void, Void>interrupt(done));
                    String notificationID = input.notificationID != null ? input.notificationID
                            : input.background && input.recovery != null ? SessionMessage.ID_create() : null;
                    Info info = new Info();
                    info.id = input.id;
                    info.type = input.type;
                    info.title = input.title;
                    info.status = RUNNING;
                    info.started_at = startedAt;
                    info.metadata = input.metadata;
                    info.notificationID = notificationID;
                    generations++;
                    Active job = new Active(info, done, backgrounded, forked, generations);
                    job.isBackgrounded = input.background;
                    job.recovery = input.recovery;
                    job.cancel = input.cancel;
                    // Background work becomes durable before its run is forked, so no drain can observe an
                    // unmarked period.
                    if (job.isBackgrounded) persistBackground(job);
                    Map<String, Active> next = new LinkedHashMap<>(map);
                    next.put(input.id, job);
                    return new Step<>(new StartResult(snapshot(job), job), next);
                });
                if (result.job() != null && result.job().isBackgrounded) {
                    updated(listed(result.info(), result.job().recovery));
                }
                if (result.job() != null) {
                    Active job = result.job();
                    Deferred<Void, Void> began = Deferred.makeUnsafe();
                    Effect<Void, Void> work = Eff.fn(() -> {
                        Eff.await(Deferred.succeed(began, null));
                        // Upstream restore(input.run): the work stays interruptible inside the uninterruptible start.
                        Exit<String, Object> exit = Effect.interruptible(input.run).runExit(Eff.current());
                        Eff.await(Effect.uninterruptible(Eff.<Void, Void>fn(() -> {
                            settle(input.id, job, exit);
                            return null;
                        })));
                        return null;
                    });
                    Eff.await(Effect.forkIn(work, job.scope));
                    // Upstream forks with startImmediately: the run has begun before start returns. A scope closing
                    // first also releases this wait, since the fiber may be interrupted before its body runs.
                    job.scope.addFinalizerUnsafe(x -> Deferred.succeed(began, null));
                    Eff.await(Deferred.await(began));
                }
                return result.info();
            }));
        }

        @Override
        public Effect<WaitResult, Void> wait(WaitInput input) {
            return Eff.fn(() -> {
                Active job = jobs.get().get(input.id);
                if (job == null) return new WaitResult(null, false);
                WaitResult result;
                if (!RUNNING.equals(job.info.status)) {
                    result = new WaitResult(snapshot(job), false);
                } else if (input.timeoutMillis == null) {
                    result = new WaitResult(Eff.await(Deferred.await(job.done)), false);
                } else if (input.timeoutMillis <= 0) {
                    result = new WaitResult(snapshot(job), true);
                } else {
                    Optional<Info> info = timeoutOption(job.done, input.timeoutMillis);
                    result = info.isPresent() ? new WaitResult(info.get(), false)
                            : new WaitResult(snapshot(job), true);
                }
                // Recoverable wait -> background is a supported handoff, even after failure.
                boolean stillRunning = result.info() != null && RUNNING.equals(result.info().status);
                if (!stillRunning && job.recovery == null) consume(input.id, job.scope);
                // A quietly cancelled job is gone, as if acknowledged: its caller reported it, so no one else does.
                if (result.info() != null && Boolean.TRUE.equals(result.info().quiet)) return new WaitResult(null, false);
                return result;
            });
        }

        private void removeBlock(BlockInput input) {
            jobs.modify(map -> {
                Active job = map.get(input.id);
                if (job == null || !RUNNING.equals(job.info.status) || job.isBackgrounded) return keep(map);
                Active next = job.copy();
                next.blockingSessions = decrementSession(job.blockingSessions, input.sessionID);
                Map<String, Active> copy = new LinkedHashMap<>(map);
                copy.put(input.id, next);
                return new Step<>(null, copy);
            });
        }

        @Override
        public Effect<BlockResult, Void> block(BlockInput input) {
            return Eff.fn(() -> {
                String parent = Eff.current().get(BlockingParent);
                boolean tracksSession = parent == null || parent.equals(input.id);
                BlockStart start = jobs.modify(map -> {
                    Active job = map.get(input.id);
                    if (job == null) return new Step<>(new BlockStart("missing", null, null, null, null), map);
                    if (!RUNNING.equals(job.info.status)) {
                        return new Step<>(new BlockStart("finished", snapshot(job), job.scope, null, null), map);
                    }
                    if (job.isBackgrounded) {
                        return new Step<>(new BlockStart("backgrounded", snapshot(job), null, null, null), map);
                    }
                    Map<String, Active> next = map;
                    if (tracksSession) {
                        Active copy = job.copy();
                        copy.blockingSessions = incrementSession(job.blockingSessions, input.sessionID);
                        next = new LinkedHashMap<>(map);
                        next.put(input.id, copy);
                    }
                    return new Step<>(new BlockStart("wait", null, job.scope, job.done, job.backgrounded), next);
                });
                if ("missing".equals(start.type())) return null;
                if ("finished".equals(start.type())) {
                    consume(input.id, start.generation());
                    return new BlockResult("finished", start.info());
                }
                if ("backgrounded".equals(start.type())) return new BlockResult("backgrounded", start.info());
                try {
                    BlockResult outcome = raceFirst(List.of(
                            Deferred.await(start.done()).map(info -> new BlockResult("finished", info)),
                            Deferred.await(start.backgrounded()).map(info -> new BlockResult("backgrounded", info))));
                    if ("finished".equals(outcome.type())) consume(input.id, start.generation());
                    return outcome;
                } finally {
                    if (tracksSession) removeBlock(input);
                }
            });
        }

        private Active markBackground(Active job) {
            Active next = job.copy();
            next.isBackgrounded = true;
            next.blockingSessions = new LinkedHashMap<>();
            if (job.recovery != null) {
                String existing = job.info.notificationID;
                next.info = job.info.copy();
                next.info.notificationID = existing != null ? existing : SessionMessage.ID_create();
            }
            persistBackground(next);
            return next;
        }

        @Override
        public Effect<Info, Void> background(String id) {
            return Eff.fn(() -> {
                BackgroundResult result = jobs.modify(map -> {
                    Active job = map.get(id);
                    // Recoverable work may finish before the caller backgrounds it.
                    if (job == null || (!RUNNING.equals(job.info.status) && job.recovery == null)) {
                        return new Step<>(new BackgroundResult(null, null, null), map);
                    }
                    if (job.isBackgrounded) return new Step<>(new BackgroundResult(snapshot(job), null, null), map);
                    Active next = markBackground(job);
                    Map<String, Active> copy = new LinkedHashMap<>(map);
                    copy.put(id, next);
                    return new Step<>(new BackgroundResult(snapshot(next), job.backgrounded,
                            listed(next.info, next.recovery)), copy);
                });
                if (result.info() != null && result.backgrounded() != null) succeed(result.backgrounded(), result.info());
                updated(result.moved());
                return result.info();
            });
        }

        @Override
        public Effect<List<Info>, Void> backgroundAll(BackgroundAllInput input) {
            return Eff.fn(() -> {
                record Moved(Info info, Deferred<Info, Void> backgrounded, opencode.schema.Job.Info listed) {}
                List<Moved> results = jobs.modify(map -> {
                    List<Moved> out = new ArrayList<>();
                    Map<String, Active> next = new LinkedHashMap<>(map);
                    for (Map.Entry<String, Active> e : map.entrySet()) {
                        Active job = e.getValue();
                        if (!RUNNING.equals(job.info.status) || job.isBackgrounded) continue;
                        if (input.type != null && !input.type.equals(job.info.type)) continue;
                        if (!job.blockingSessions.containsKey(input.sessionID)) continue;
                        Active updatedJob = markBackground(job);
                        out.add(new Moved(snapshot(updatedJob), job.backgrounded,
                                listed(updatedJob.info, updatedJob.recovery)));
                        next.put(e.getKey(), updatedJob);
                    }
                    return new Step<>(out, next);
                });
                for (Moved item : results) succeed(item.backgrounded(), item.info());
                for (Moved item : results) updated(item.listed());
                List<Info> infos = new ArrayList<>();
                for (Moved item : results) infos.add(item.info());
                return infos;
            });
        }

        // "caller" saves a cancelled outbox row for its notice, "quiet" leaves no row and no entry, and "teardown"
        // (cancelSession) only stops the work. Uninterruptible: once the entry says cancelled, the rest must run.
        private Effect<Info, Void> cancelInternal(String id, String mode) {
            return Effect.<Info, Void>uninterruptible(Eff.fn(() -> {
                boolean quiet = "quiet".equals(mode);
                long completedAt = Clock.nowMillis();
                CancelResult result = jobs.modify(map -> {
                    Active job = map.get(id);
                    if (job == null) return new Step<>(new CancelResult(null, null, null, null, null), map);
                    if (!RUNNING.equals(job.info.status)) {
                        return new Step<>(new CancelResult(snapshot(job), null, job.scope, null, null), map);
                    }
                    // Settling work is already reporting its outcome, so a quiet cancel can't keep it from notifying.
                    if (quiet && job.settling) return new Step<>(new CancelResult(snapshot(job), null, null, null, null), map);
                    Active next = job.copy();
                    next.blockingSessions = new LinkedHashMap<>();
                    next.cancelledByCaller = !"teardown".equals(mode);
                    Info info = job.info.copy();
                    info.status = CANCELLED;
                    info.completed_at = completedAt;
                    if (quiet) info.quiet = Boolean.TRUE;
                    next.info = info;
                    // Settling work owns its outbox row: the settlement commit writes or deletes it.
                    if (quiet && job.info.notificationID != null) db.delete(job.info.notificationID);
                    else if ("caller".equals(mode) && !job.settling) persistBackground(next);
                    Map<String, Active> copy = new LinkedHashMap<>(map);
                    copy.put(id, next);
                    return new Step<>(new CancelResult(snapshot(next), job.done, job.scope, job.cancel,
                            listed(next.info, job.recovery)), copy);
                });
                // A failing hook must not keep the job from settling.
                if (result.cancel() != null) {
                    try {
                        Eff.await(result.cancel());
                    } catch (RuntimeException ignored) {
                        // ignoreCause: a failing hook must not keep the job from settling
                    }
                }
                if (result.info() != null && result.done() != null) succeed(result.done(), result.info());
                if (result.done() != null) updated(result.listed());
                if (result.scope() != null) Eff.await(Scope.close(result.scope(), Exit.void_()));
                if (result.scope() != null && result.info() != null) consume(id, result.scope());
                // Nothing acknowledges a quiet cancel, so its entry goes now. Waiters already got its info above.
                if (result.info() != null && Boolean.TRUE.equals(result.info().quiet) && result.scope() != null) {
                    Scope.Closeable closed = result.scope();
                    jobs.modify(map -> {
                        Active current = map.get(id);
                        if (current == null || current.scope != closed) return keep(map);
                        Map<String, Active> next = new LinkedHashMap<>(map);
                        next.remove(id);
                        return new Step<>(null, next);
                    });
                }
                return result.info();
            }));
        }

        @Override
        public Effect<Info, Void> cancel(String id, boolean quiet) {
            return Eff.fn(() -> Eff.await(cancelInternal(id, quiet ? "quiet" : "caller")));
        }

        @Override
        public Effect<List<Info>, Void> cancelSession(String sessionID, boolean quiet) {
            return Eff.fn(() -> {
                List<String> ids = new ArrayList<>();
                for (Active job : jobs.get().values()) {
                    if (RUNNING.equals(job.info.status) && matchesSession(job, sessionID)) ids.add(job.info.id);
                }
                List<Info> cancelled = new ArrayList<>();
                for (String id : ids) {
                    Info info = Eff.await(cancelInternal(id, quiet ? "quiet" : "teardown"));
                    if (info != null) cancelled.add(info);
                }
                db.deleteForSession(sessionID);
                jobs.modify(map -> {
                    Map<String, Active> next = new LinkedHashMap<>(map);
                    for (Map.Entry<String, Active> e : map.entrySet()) {
                        if (matchesSession(e.getValue(), sessionID)) next.remove(e.getKey());
                    }
                    return new Step<>(null, next);
                });
                return cancelled;
            });
        }

        @Override
        public Effect<List<Background>, Void> pendingBackground() {
            return Eff.fn(() -> {
                List<Background> out = new ArrayList<>();
                for (Sql.Row row : db.selectOrdered()) {
                    if (row.recovery() == null) continue;
                    out.add(new Background(row.id(), row.notificationID(), row.recovery(), row.status(), row.output(),
                            row.error()));
                }
                return out;
            });
        }

        @Override
        public Effect<List<Recovery>, Void> runningBackground() {
            return Eff.fn(() -> {
                List<Recovery> out = new ArrayList<>();
                for (Active job : jobs.get().values()) {
                    if (job.isBackgrounded && RUNNING.equals(job.info.status) && !job.settling && !job.consumed
                            && job.recovery != null) {
                        out.add(job.recovery);
                    }
                }
                return out;
            });
        }

        @Override
        public Effect<List<opencode.schema.Job.Info>, Void> backgroundJobs() {
            return Eff.fn(() -> JobList.read(db, () -> {
                Map<String, Active> snapshot = jobs.get();
                return snapshot;
            }));
        }

        @Override
        public Effect<Void, Void> completeBackground(String notificationID, String wakeParent) {
            return Eff.fn(() -> {
                jobs.modify(map -> {
                    db.acknowledge(notificationID, wakeParent);
                    Map.Entry<String, Active> entry = null;
                    for (Map.Entry<String, Active> e : map.entrySet()) {
                        if (notificationID.equals(e.getValue().info.notificationID)) {
                            entry = e;
                            break;
                        }
                    }
                    if (entry == null) return keep(map);
                    Map<String, Active> next = new LinkedHashMap<>(map);
                    // Still-running work keeps its entry, but must not persist its row again when it settles.
                    if (RUNNING.equals(entry.getValue().info.status)) next.put(entry.getKey(), withConsumed(entry.getValue()));
                    else next.remove(entry.getKey());
                    return new Step<>(null, next);
                });
                return null;
            });
        }

        @Override
        public Effect<Boolean, Void> isCancelled(String id) {
            return Eff.fn(() -> {
                Active job = jobs.get().get(id);
                return job != null && job.cancelledByCaller;
            });
        }

        @Override
        public Effect<Generation, Void> currentGeneration(String id) {
            return Eff.fn(() -> {
                Active job = jobs.get().get(id);
                if (job == null) return null;
                return new Generation(job.generation, RUNNING.equals(job.info.status) && !job.settling);
            });
        }

        @Override
        public Effect<SubagentReportState, Void> prepareSubagentReport(String id, Long boundGeneration) {
            return Eff.fn(() -> jobs.modify(map -> {
                Active job = map.get(id);
                // A generation reports at most once, even when an earlier attempt only observed a cancel.
                if (job == null || !job.isBackgrounded || job.reported || job.info.notificationID == null
                        || !(job.recovery instanceof Recovery.Subagent)) {
                    return new Step<>(new SubagentReportState.None(), map);
                }
                boolean live = RUNNING.equals(job.info.status) && !job.settling;
                // A cancel within this busy period already consumed the live entry, but it still belongs here.
                boolean cancelled = CANCELLED.equals(job.info.status)
                        && (boundGeneration == null || job.generation == boundGeneration);
                if (!live && !cancelled) return new Step<>(new SubagentReportState.None(), map);
                Active updatedJob = job.copy();
                updatedJob.reported = true;
                if (RUNNING.equals(job.info.status)) updatedJob.settling = true;
                Map<String, Active> next = new LinkedHashMap<>(map);
                next.put(id, updatedJob);
                return new Step<>(new SubagentReportState.Reported(job.info.notificationID,
                        (Recovery.Subagent) job.recovery, job.info.started_at), next);
            }));
        }

        @Override
        public Effect<Void, Void> recordSubagentReport(SubagentOutboxReport report) {
            return Eff.fn(() -> {
                long now = Clock.nowMillis();
                Recovery.Subagent r = report.recovery();
                db.upsert(new Sql.Row(report.notificationID(), r.childSessionID(), r.parentSessionID(),
                        r.childSessionID(), "subagent", r.description(), report.status(), report.output(),
                        report.error(), r, report.startedAt() != null ? report.startedAt() : now, now));
                return null;
            });
        }

        @Override
        public Effect<Void, Void> deleteBackgroundRow(String notificationID) {
            return Eff.fn(() -> {
                db.delete(notificationID);
                return null;
            });
        }
    }
}
