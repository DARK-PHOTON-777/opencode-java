package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Cause;
import effect4j.Deferred;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Scope;
import effect4j.test.T;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import opencode.core.job.Recovery;
import opencode.core.job.Sql;
import opencode.schema.SessionMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/job.test.ts (describe "Job"), case for case with the same titles. Three cases need modules not
 * yet ported and are {@code @Disabled} with the upstream path that is missing. The session-blocking cases wait on
 * {@link Job#blockingSessions} because virtual-thread fibers do not register synchronously as upstream fibers do.
 */
final class JobTest {
    static final String SESSION = "ses_parent";

    Sql.Memory db;
    Scope.Closeable scope;
    Job.Service jobs;

    @BeforeEach
    void setup() {
        db = new Sql.Memory();
        scope = Scope.makeUnsafe();
        jobs = Job.make(db, null, scope);
    }

    @AfterEach
    void teardown() {
        T.run(Scope.close(scope, Exit.void_()));
    }

    // ------------------------------------------------------------------ helpers

    static <A> Deferred<A, Void> deferred() {
        return Deferred.makeUnsafe();
    }

    static <A> void succeed(Deferred<A, Void> d, A value) {
        Eff.await(Deferred.succeed(d, value));
    }

    static <A> A awaitDeferred(Deferred<A, Void> d) {
        return Eff.await(Deferred.await(d));
    }

    /** Runs {@code value} once {@code latch} is released (upstream {@code Deferred.await(latch).pipe(Effect.as(value))}). */
    static Effect<String, Object> after(Deferred<Void, Void> latch, String value) {
        return Eff.fn(() -> {
            Eff.await(Deferred.await(latch));
            return value;
        });
    }

    /** A run that never completes on its own; it is interrupted by cancel or scope teardown. */
    static Effect<String, Object> never() {
        Deferred<Void, Void> forever = deferred();
        return Eff.fn(() -> {
            Eff.await(Deferred.await(forever));
            return null;
        });
    }

    /** Upstream {@code Effect.never.pipe(Effect.ensuring(Deferred.succeed(d, undefined)))}. */
    static Effect<String, Object> neverEnsuring(Deferred<Void, Void> d) {
        Deferred<Void, Void> forever = deferred();
        return Eff.fn(() -> {
            try {
                Eff.await(Deferred.await(forever));
            } finally {
                // Upstream ensuring runs its finalizer uninterruptibly; the fiber is already interrupted here.
                Eff.await(Effect.uninterruptible(Deferred.succeed(d, null)));
            }
            return null;
        });
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** The matchable shape of a job snapshot (records match by component; {@link Job.Info} is a class). */
    static Map<String, Object> view(Job.Info info) {
        if (info == null) return null;
        return map("id", info.id, "type", info.type, "title", info.title, "status", info.status,
                "started_at", info.started_at, "completed_at", info.completed_at, "output", info.output,
                "error", info.error, "metadata", info.metadata, "notificationID", info.notificationID,
                "quiet", info.quiet);
    }

    static Map<String, Object> view(Job.WaitResult result) {
        return map("info", view(result.info()), "timedOut", result.timedOut());
    }

    static Map<String, Object> view(Job.BlockResult result) {
        return map("type", result.type(), "info", view(result.info()));
    }

    static List<Object> views(List<Job.Info> infos) {
        List<Object> out = new ArrayList<>();
        for (Job.Info info : infos) out.add(view(info));
        return out;
    }

    static Job.Background find(List<Job.Background> rows, String id) {
        return rows.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
    }

    /** Waits until the forked {@code block} fiber for {@code id} has registered its session. */
    static void awaitBlocked(Job.Service service, String id) throws InterruptedException {
        while (Job.blockingSessions(service, id).isEmpty()) Thread.sleep(1);
    }

    /** Runs an effect, failing the test if it does not finish within a second (upstream {@code timeout("1 second")}). */
    static <A> A withinSecond(Effect<A, ?> eff) {
        try {
            return CompletableFuture.supplyAsync(() -> T.run(eff)).get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("timed out after 1 second", e);
        }
    }

    static boolean isInterruptExit(Exit<?, ?> exit) {
        if (!(exit instanceof Exit.Die<?, ?> d)) return false;
        if (d.defect() instanceof Fiber.Interrupted) return true;
        return d.defect() instanceof Exit.CauseException ce && ce.cause().hasInterruptsOnly();
    }

    /** Upstream {@code Effect.sync(() => cancelled.push(id))} as a cancel hook. */
    static Effect<Void, Void> hook(List<String> sink, String id) {
        return Eff.fn(() -> {
            sink.add(id);
            return null;
        });
    }

    static Recovery.Subagent subagent(String parent, String child, String agent, String description) {
        return new Recovery.Subagent(child, agent, description, parent, null);
    }

    static Recovery.Shell shell(String session, String shellID, String command) {
        return new Recovery.Shell(session, shellID, command);
    }

    /** Stand-in for upstream {@code Integration.AuthorizationError} (the Integration module is not ported). */
    static final class AuthorizationError extends RuntimeException {
        AuthorizationError(Throwable cause) {
            super(cause.getMessage(), cause);
        }
    }

    // ------------------------------------------------------------------ cases

    @Test
    @DisplayName("tracks process-local work through explicit observation")
    void tracksProcessLocalWork() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Job.Info job = Eff.await(jobs.start(
                    Job.StartInput.of("job_metadata", "test", after(latch, "done")).metadata(map("durable", false))));

            expect(view(job)).toMatchObject(map("type", "test", "status", "running", "metadata", map("durable", false)));
            expect(view(Eff.await(jobs.wait(new Job.WaitInput("job_metadata", 0L)))))
                    .toMatchObject(map("timedOut", true, "info", map("status", "running")));

            succeed(latch, null);
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id)))))
                    .toMatchObject(map("timedOut", false, "info", map("status", "completed", "output", "done")));
            return null;
        });
    }

    @Test
    @DisplayName("publishes jobs before starting immediately settling work")
    void publishesJobsBeforeStarting() {
        T.live(() -> {
            for (int index = 0; index < 100; index++) {
                String id = "job_immediate_start_" + index;
                int i = index;
                Effect<String, Object> run = Eff.fn(() -> {
                    Job.Info info = Eff.await(jobs.get(id));
                    if (info != null && "running".equals(info.status)) return "done-" + i;
                    throw new Eff.Failed("job started before publish");
                });
                Job.Info job = Eff.await(jobs.start(Job.StartInput.of(id, "test", run)));
                expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id)))))
                        .toMatchObject(map("timedOut", false, "info", map("status", "completed", "output", "done-" + i)));
            }
            return null;
        });
    }

    @Test
    @DisplayName("preserves authorization and complete failure details without stacks")
    void preservesAuthorizationDetails() {
        T.live(() -> {
            Effect<String, Object> failing = Effect.failCause(Cause.combine(
                    Cause.fail(new AuthorizationError(new RuntimeException("authorization failed",
                            new RuntimeException("token expired")))),
                    // Effect4j defects are Throwables: the non-Error defect value is carried as its JSON message.
                    Cause.die(new RuntimeException("{\"code\":\"cleanup_failed\"}"))));
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("job_failure", "test", failing)));

            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info()))
                    .toMatchObject(map("status", "error",
                            "error", "authorization failed\nCaused by: token expired\n{\"code\":\"cleanup_failed\"}"));
            return null;
        });
    }

    @Test
    @DisplayName("reuses running work when started again with the same ID")
    void reusesRunningWork() {
        T.live(() -> {
            Deferred<String, Void> output = deferred();
            Job.Info job = Eff.await(jobs.start(
                    Job.StartInput.of("job_reused", "test", Eff.fn(() -> awaitDeferred(output)))));

            Job.Info again = Eff.await(jobs.start(Job.StartInput.of(job.id, "duplicate",
                    Effect.die(new IllegalStateException("Duplicate work must not run")))));
            expect(again).toEqual(job);

            succeed(output, "original output");
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info()))
                    .toMatchObject(map("type", "test", "status", "completed", "output", "original output"));
            return null;
        });
    }

    @Test
    @DisplayName("ignores an obsolete callback after a cancellation waiter starts a same-ID replacement")
    void ignoresObsoleteCallback() {
        T.live(() -> {
            // The run hands its resume callback out, then waits; the callback settles the stale output if called.
            Deferred<Runnable, Void> callback = deferred();
            Deferred<String, Void> stale = deferred();
            Deferred<String, Void> output = deferred();
            Deferred<Void, Void> finalized = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("job_replaced", "test", Eff.fn(() -> {
                succeed(callback, (Runnable) () -> Deferred.doneUnsafe(stale, Exit.<String, Void>succeed("obsolete output")));
                return awaitDeferred(stale);
            }))));
            Runnable complete = awaitDeferred(callback);

            // Cancellation wakes waiters before closing the old scope, allowing the old callback to race replacement.
            Fiber<Void, Void> replacement = Eff.await(Effect.fork(Eff.<Void, Void>fn(() -> {
                Job.WaitResult result = Eff.await(jobs.wait(Job.WaitInput.of(job.id)));
                expect(result.info().status).toBe("cancelled");
                Eff.await(jobs.start(Job.StartInput.of(job.id, "replacement", Eff.fn(() -> {
                    String value = awaitDeferred(output);
                    succeed(finalized, null);
                    return value;
                }))));
                complete.run();
                return null;
            })));

            Eff.await(jobs.cancel(job.id));
            Eff.await(Fiber.join(replacement));
            expect(view(Eff.await(jobs.get(job.id))))
                    .toMatchObject(map("type", "replacement", "status", "running"));
            expect(Deferred.isDoneUnsafe(finalized)).toBe(false);

            succeed(output, "replacement output");
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info()))
                    .toMatchObject(map("type", "replacement", "status", "completed", "output", "replacement output"));
            expect(Deferred.isDoneUnsafe(finalized)).toBe(true);
            return null;
        });
    }

    @Test
    @DisplayName("returns finished from a blocking wait when completion wins")
    void returnsFinishedFromBlockingWait() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("job_finished", "test", after(latch, "done"))));
            Fiber<Job.BlockResult, Void> waiting = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(job.id, SESSION)), scope));

            succeed(latch, null);

            expect(view(Eff.await(Fiber.join(waiting))))
                    .toMatchObject(map("type", "finished", "info", map("status", "completed", "output", "done")));
            expect(Eff.await(jobs.background(job.id))).toBeUndefined();
            return null;
        });
    }

    @Test
    @DisplayName("returns backgrounded from a blocking wait when background wins")
    void returnsBackgroundedFromBlockingWait() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("job_backgrounded", "test", after(latch, "done"))));
            Fiber<Job.BlockResult, Void> waiting = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(job.id, SESSION)), scope));

            expect(view(Eff.await(jobs.background(job.id)))).toMatchObject(map("id", job.id, "status", "running"));
            expect(view(Eff.await(Fiber.join(waiting))))
                    .toMatchObject(map("type", "backgrounded", "info", map("id", job.id, "status", "running")));

            succeed(latch, null);
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id)))))
                    .toMatchObject(map("timedOut", false, "info", map("status", "completed", "output", "done")));
            return null;
        });
    }

    @Test
    @DisplayName("backgrounds only jobs actively blocking a session")
    void backgroundsOnlyJobsActivelyBlocking() {
        T.live(() -> {
            String parent = "ses_parent";
            String other = "ses_other";
            Deferred<Void, Void> latch = deferred();
            Job.Info first = Eff.await(jobs.start(Job.StartInput.of("job_first", "test", after(latch, "first"))));
            Job.Info second = Eff.await(jobs.start(Job.StartInput.of("job_second", "test", after(latch, "second"))));
            Job.Info third = Eff.await(jobs.start(Job.StartInput.of("job_third", "other", after(latch, "third"))));
            Fiber<Job.BlockResult, Void> firstWait = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(first.id, parent)), scope));
            Fiber<Job.BlockResult, Void> secondWait = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(second.id, other)), scope));
            Fiber<Job.BlockResult, Void> thirdWait = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(third.id, parent)), scope));
            try {
                awaitBlocked(jobs, first.id);
                awaitBlocked(jobs, second.id);
                awaitBlocked(jobs, third.id);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }

            List<Job.Info> backgrounded = Eff.await(jobs.backgroundAll(new Job.BackgroundAllInput(parent, "test")));
            expect(views(backgrounded)).toMatchObject(List.of(map("id", first.id)));
            expect(view(Eff.await(Fiber.join(firstWait))))
                    .toMatchObject(map("type", "backgrounded", "info", map("id", first.id)));

            succeed(latch, null);
            expect(view(Eff.await(Fiber.join(secondWait))))
                    .toMatchObject(map("type", "finished", "info", map("id", second.id)));
            expect(view(Eff.await(Fiber.join(thirdWait))))
                    .toMatchObject(map("type", "finished", "info", map("id", third.id)));
            return null;
        });
    }

    @Test
    @DisplayName("retains background ownership and terminal output until notification acknowledgment")
    void retainsBackgroundOwnership() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Recovery.Shell recovery = shell("ses_background_shell", "shell_background", "echo done");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.shellID(), "shell", after(latch, "done"))
                    .recovery(recovery)));

            expect(find(Eff.await(jobs.pendingBackground()), job.id)).toBeUndefined();
            Job.Info background = Eff.await(jobs.background(job.id));

            Job.Background running = find(Eff.await(jobs.pendingBackground()), job.id);
            expect(running).toBeDefined();
            expect(running.recovery()).toEqual(recovery);
            expect(running.status()).toBe("running");
            expect(running.notificationID()).toStartWith("msg_");
            expect(background.notificationID).toBe(running.notificationID());

            succeed(latch, null);
            Eff.await(jobs.wait(Job.WaitInput.of(job.id)));

            Job.Background completed = find(Eff.await(jobs.pendingBackground()), job.id);
            expect(completed).toBeDefined();
            expect(completed.notificationID()).toBe(running.notificationID());
            expect(completed.recovery()).toEqual(recovery);
            expect(completed.status()).toBe("completed");
            expect(completed.output()).toBe("done");

            Eff.await(jobs.completeBackground(completed.notificationID()));
            expect(find(Eff.await(jobs.pendingBackground()), job.id)).toBeUndefined();
            return null;
        });
    }

    @Test
    @DisplayName("persists backgroundAll ownership before releasing a blocked subagent")
    void persistsBackgroundAllOwnership() {
        T.live(() -> {
            String parent = "ses_background_parent";
            Deferred<Void, Void> latch = deferred();
            Recovery.Subagent recovery = subagent(parent, "ses_background_child", "explore", "Explore background recovery");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent",
                    after(latch, "done")).recovery(recovery)));
            Fiber<Job.BlockResult, Void> waiting = Eff.await(
                    Effect.forkIn(jobs.block(new Job.BlockInput(job.id, parent)), scope));
            try {
                awaitBlocked(jobs, job.id);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }

            Eff.await(jobs.backgroundAll(new Job.BackgroundAllInput(parent, null)));
            expect(view(Eff.await(Fiber.join(waiting))))
                    .toMatchObject(map("type", "backgrounded", "info", map("id", job.id)));

            Job.Background marker = find(Eff.await(jobs.pendingBackground()), job.id);
            expect(marker).toBeDefined();
            expect(marker.recovery()).toEqual(recovery);
            expect(marker.status()).toBe("running");

            Eff.await(jobs.cancel(job.id));
            expect(find(Eff.await(jobs.pendingBackground()), job.id))
                    .toMatchObject(new Job.Background(null, marker.notificationID(), null, "cancelled", null, null));
            Eff.await(jobs.completeBackground(marker.notificationID()));
            return null;
        });
    }

    @Test
    @DisplayName("retains terminal errors for recovery until notification acknowledgment")
    void retainsTerminalErrors() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("shell_error", "shell",
                    Eff.fn(() -> {
                        awaitDeferred(latch);
                        throw new Eff.Failed(new RuntimeException("shell failed"));
                    })).recovery(shell("ses_background_error", "shell_error", "exit 1"))));

            Eff.await(jobs.background(job.id));
            succeed(latch, null);
            Eff.await(jobs.wait(Job.WaitInput.of(job.id)));

            Job.Background marker = find(Eff.await(jobs.pendingBackground()), job.id);
            expect(marker).toBeDefined();
            expect(marker.status()).toBe("error");
            expect(marker.error()).toBe("shell failed");
            Eff.await(jobs.completeBackground(marker.notificationID()));
            return null;
        });
    }

    @Test
    @DisplayName("durably backgrounds recoverable work that has already failed")
    void durablyBackgroundsFailedWork() {
        T.live(() -> {
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("shell_immediate_error", "shell",
                    Effect.fail(new RuntimeException("shell failed")))
                    .recovery(shell("ses_immediate_error", "shell_immediate_error", "exit 1"))));
            expect(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info().status).toBe("error");

            Job.Info background = Eff.await(jobs.background(job.id));
            expect(background.notificationID).toStartWith("msg_");
            List<Job.Background> pending = Eff.await(jobs.pendingBackground());
            expect(pending).toHaveLength(1);
            expect(pending.get(0).id()).toBe(job.id);
            expect(pending.get(0).notificationID()).toBe(background.notificationID);
            expect(pending.get(0).status()).toBe("error");
            expect(pending.get(0).error()).toBe("shell failed");
            return null;
        });
    }

    @Test
    @DisplayName("recovers a background marker after its process-local registry closes")
    void recoversBackgroundMarker() {
        T.live(() -> {
            Scope.Closeable previousScope = Scope.makeUnsafe();
            Job.Service previous = Job.make(db, null, previousScope);
            Job.Info job = Eff.await(previous.start(Job.StartInput.of("shell_restart", "shell", never())
                    .recovery(shell("ses_background_restart", "shell_restart", "sleep 60"))));
            Eff.await(previous.background(job.id));
            Eff.await(Scope.close(previousScope, Exit.void_()));

            Job.Service current = Job.make(db, null, scope);
            Job.Background marker = find(Eff.await(current.pendingBackground()), job.id);
            expect(marker).toBeDefined();
            expect(marker.status()).toBe("running");
            Eff.await(current.completeBackground(marker.notificationID()));
            return null;
        });
    }

    @Test
    @DisplayName("preserves running background ownership when its work is interrupted")
    void preservesRunningBackgroundOwnership() {
        T.live(() -> {
            Deferred<Void, Void> interrupted = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("ses_interrupted_child", "subagent",
                    Eff.fn(() -> {
                        awaitDeferred(interrupted);
                        throw new Fiber.Interrupted(null);
                    })).recovery(subagent("ses_interrupted_parent", "ses_interrupted_child", "explore",
                    "Continue after shutdown"))));
            Eff.await(jobs.background(job.id));
            succeed(interrupted, null);
            Eff.await(jobs.wait(Job.WaitInput.of(job.id)));

            Job.Background marker = find(Eff.await(jobs.pendingBackground()), job.id);
            expect(marker).toBeDefined();
            expect(marker.status()).toBe("running");
            Eff.await(jobs.completeBackground(marker.notificationID()));
            return null;
        });
    }

    @Test
    @DisplayName("interrupts live work without promising settlement after the owning process-local scope closes")
    void interruptsLiveWorkAfterScopeCloses() {
        T.live(() -> {
            Scope.Closeable owner = Scope.makeUnsafe();
            Deferred<Void, Void> interrupted = deferred();
            Job.Service owned = Job.make(db, null, owner);
            Job.Info job = Eff.await(owned.start(Job.StartInput.of("job_abandoned", "test", neverEnsuring(interrupted))));

            Eff.await(Scope.close(owner, Exit.void_()));

            withinSecond(Deferred.await(interrupted));
            // The abandoned in-memory registry is not a durable observation channel.
            expect(view(Eff.await(owned.get(job.id)))).toMatchObject(map("status", "running"));
            return null;
        });
    }

    @Test
    @DisplayName("interrupts observers without settling a background job, or running its cancel hook, on teardown")
    void interruptsObserversWithoutSettling() {
        T.live(() -> {
            Scope.Closeable owner = Scope.makeUnsafe();
            Job.Service owned = Job.make(db, null, owner);
            AtomicInteger cancels = new AtomicInteger();
            Job.Info job = Eff.await(owned.start(Job.StartInput.of("shell_teardown", "shell", never())
                    .recovery(shell("ses_teardown", "shell_teardown", "sleep 60"))
                    .cancel(Eff.fn(() -> {
                        cancels.incrementAndGet();
                        return null;
                    }))));
            Job.Info backgrounded = Eff.await(owned.background(job.id));
            Fiber<Job.WaitResult, Void> observer = Eff.await(Effect.fork(owned.wait(Job.WaitInput.of(job.id))));

            Eff.await(Scope.close(owner, Exit.void_()));

            Exit<Job.WaitResult, Void> observed = withinSecond(Fiber.await(observer));
            expect(isInterruptExit(observed)).toBe(true);
            expect(cancels.get()).toBe(0);
            Job.Service current = Job.make(db, null, scope);
            List<Job.Background> pending = Eff.await(current.pendingBackground());
            expect(pending).toHaveLength(1);
            expect(pending.get(0).id()).toBe(job.id);
            expect(pending.get(0).notificationID()).toBe(backgrounded.notificationID);
            expect(pending.get(0).status()).toBe("running");
            if (backgrounded.notificationID != null) Eff.await(current.completeBackground(backgrounded.notificationID));
            return null;
        });
    }

    @Test
    @DisplayName("runs a job's cancel hook when it is cancelled, alone or with its session")
    void runsCancelHook() {
        T.live(() -> {
            List<String> cancelled = new ArrayList<>();
            String session = "ses_cancel_hook";
            Eff.await(jobs.start(Job.StartInput.of("shell_cancel_one", "shell", never())
                    .recovery(shell(session, "shell_cancel_one", "x")).cancel(hook(cancelled, "shell_cancel_one"))));
            Eff.await(jobs.start(Job.StartInput.of("shell_cancel_session", "shell", never())
                    .recovery(shell(session, "shell_cancel_session", "x")).cancel(hook(cancelled, "shell_cancel_session"))));
            Eff.await(jobs.cancel("shell_cancel_one"));
            Eff.await(jobs.cancelSession(session));
            expect(cancelled).toEqual(List.of("shell_cancel_one", "shell_cancel_session"));

            // A quiet cancel runs the hook too, and its work still sees a caller cancel as it stops.
            List<Boolean> seen = new ArrayList<>();
            Effect<String, Object> quietRun = Eff.fn(() -> {
                try {
                    Eff.await(Deferred.await(deferred()));
                } catch (RuntimeException interrupted) {
                    if (!Job.isInterrupted(interrupted)) throw interrupted;
                    seen.add(Eff.await(Effect.uninterruptible(jobs.isCancelled("shell_cancel_quiet"))));
                    throw interrupted;
                }
                return null;
            });
            Job.Info quiet = Eff.await(jobs.start(Job.StartInput.of("shell_cancel_quiet", "shell", quietRun)
                    .recovery(shell(session, "shell_cancel_quiet", "x")).cancel(hook(cancelled, "shell_cancel_quiet"))));
            Eff.await(jobs.background(quiet.id));
            expect(view(Eff.await(jobs.cancel(quiet.id, true))))
                    .toMatchObject(map("status", "cancelled", "quiet", true));
            expect(cancelled).toContain("shell_cancel_quiet");
            expect(seen).toEqual(List.of(true));
            expect(Eff.await(jobs.get(quiet.id))).toBeUndefined();
            List<String> pendingIDs = new ArrayList<>();
            for (Job.Background row : Eff.await(jobs.pendingBackground())) pendingIDs.add(row.id());
            expect(pendingIDs).not.toContain(quiet.id);
            return null;
        });
    }

    @Test
    @DisplayName("cancels running session jobs and removes unacknowledged SQLite job rows on cancelSession")
    void cancelsSessionJobsAndRemovesRows() {
        T.live(() -> {
            String session = "ses_cleanup_owner";
            String otherSession = "ses_cleanup_other";
            Deferred<Void, Void> interrupted = deferred();

            Job.Info owned = Eff.await(jobs.start(Job.StartInput.of("job_cleanup_owned", "shell",
                    neverEnsuring(interrupted)).recovery(shell(session, "job_cleanup_owned", "bun run dev"))));
            Job.Info other = Eff.await(jobs.start(Job.StartInput.of("job_cleanup_other", "shell",
                    Effect.succeed("kept")).recovery(shell(otherSession, "job_cleanup_other", "bun test"))));
            Eff.await(jobs.background(owned.id));
            Eff.await(jobs.background(other.id));
            Eff.await(jobs.wait(Job.WaitInput.of(other.id)));

            List<Job.Info> cancelled = Eff.await(jobs.cancelSession(session));
            expect(views(cancelled)).toMatchObject(List.of(map("id", owned.id, "status", "cancelled")));
            withinSecond(Deferred.await(interrupted));

            List<Sql.Row> rows = db.selectOrdered();
            List<Sql.Row> ownedRows = new ArrayList<>();
            for (Sql.Row row : rows) {
                if (session.equals(row.sessionID()) || session.equals(row.childSessionID())) ownedRows.add(row);
            }
            expect(ownedRows).toEqual(List.of());
            List<Job.Background> remaining = Eff.await(jobs.pendingBackground());
            expect(remaining).toHaveLength(1);
            expect(remaining.get(0).id()).toBe(other.id);
            expect(remaining.get(0).status()).toBe("completed");
            expect(remaining.get(0).output()).toBe("kept");
            Eff.await(jobs.completeBackground(remaining.get(0).notificationID()));
            return null;
        });
    }

    @Test
    @DisplayName("does not restore a consumed background row when its running work settles")
    void doesNotRestoreConsumedRow() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of("shell_consumed_before_settle", "shell",
                    after(latch, "done")).recovery(shell("ses_consumed_before_settle", "shell_consumed_before_settle",
                    "bun test"))));

            Job.Info background = Eff.await(jobs.background(job.id));
            if (background == null || background.notificationID == null) throw new AssertionError("background marker missing");
            Fiber<Job.WaitResult, Void> waiting = Eff.await(
                    Effect.forkIn(jobs.wait(Job.WaitInput.of(job.id)), scope));

            Eff.await(jobs.completeBackground(background.notificationID));
            expect(Eff.await(jobs.pendingBackground())).toEqual(List.of());
            expect(Eff.await(jobs.backgroundJobs())).toEqual(List.of());

            succeed(latch, null);
            expect(view(Eff.await(Fiber.join(waiting))).get("info")).toMatchObject(map("status", "completed", "output", "done"));
            // Settling a consumed job must not re-insert the row its notification already cleared.
            expect(Eff.await(jobs.pendingBackground())).toEqual(List.of());
            expect(Eff.await(jobs.backgroundJobs())).toEqual(List.of());
            expect(Eff.await(jobs.get(job.id))).toBeUndefined();
            return null;
        });
    }

    @Test
    @DisplayName("classifies a backgrounded subagent report and marks it settling")
    void classifiesBackgroundedReport() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Recovery.Subagent recovery = subagent("ses_report_parent", "ses_report_child", "explore", "Report work");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent",
                    after(latch, "done")).title("Report work").recovery(recovery).background(true)));
            if (job.notificationID == null) throw new AssertionError("background marker missing");

            expect(Eff.await(jobs.currentGeneration(job.id))).toMatchObject(map("running", true));
            expect(Eff.await(jobs.prepareSubagentReport(job.id)))
                    .toEqual(new Job.SubagentReportState.Reported(job.notificationID, recovery, job.started_at));
            expect(Eff.await(jobs.currentGeneration(job.id))).toMatchObject(map("running", false));
            expect(Eff.await(jobs.prepareSubagentReport(job.id))).toEqual(new Job.SubagentReportState.None());
            expect(Eff.await(jobs.currentGeneration("job_missing"))).toBeUndefined();

            succeed(latch, null);
            Eff.await(jobs.wait(Job.WaitInput.of(job.id)));
            // The settlement commit owns the terminal row while this generation is settling.
            List<Job.Background> settling = Eff.await(jobs.pendingBackground());
            expect(settling).toHaveLength(1);
            expect(settling.get(0).notificationID()).toBe(job.notificationID);
            expect(settling.get(0).status()).toBe("running");

            Eff.await(jobs.recordSubagentReport(new Job.SubagentOutboxReport(job.notificationID, recovery, "completed",
                    "done", null, job.started_at)));
            List<Job.Background> recorded = Eff.await(jobs.pendingBackground());
            expect(recorded).toHaveLength(1);
            expect(recorded.get(0).notificationID()).toBe(job.notificationID);
            expect(recorded.get(0).status()).toBe("completed");
            expect(recorded.get(0).output()).toBe("done");
            Eff.await(jobs.completeBackground(job.notificationID));
            return null;
        });
    }

    @Test
    @DisplayName("starts a fresh generation while the previous subagent report is settling")
    void startsFreshGeneration() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Recovery.Subagent recovery = subagent("ses_settling_parent", "ses_settling_child", "explore", "Settling work");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent",
                    after(latch, "old")).recovery(recovery).background(true)));
            Job.Generation generation = Eff.await(jobs.currentGeneration(job.id));
            if (generation == null) throw new AssertionError("generation missing");
            Fiber<Job.WaitResult, Void> oldWait = Eff.await(Effect.forkIn(jobs.wait(Job.WaitInput.of(job.id)), scope));

            expect(Eff.await(jobs.prepareSubagentReport(job.id))).toBeInstanceOf(Job.SubagentReportState.Reported.class);
            expect(Eff.await(jobs.currentGeneration(job.id)))
                    .toEqual(new Job.Generation(generation.generation(), false));

            Deferred<String, Void> replacementLatch = deferred();
            Eff.await(jobs.start(Job.StartInput.of(job.id, "subagent", awaitingString(replacementLatch))
                    .recovery(recovery).background(true)));
            Job.Generation current = Eff.await(jobs.currentGeneration(job.id));
            expect(current.generation()).not.toBe(generation.generation());
            expect(current.running()).toBe(true);

            succeed(latch, null);
            // The superseded generation still resolves its waiters instead of dropping the settlement.
            expect(view(Eff.await(Fiber.join(oldWait))))
                    .toMatchObject(map("timedOut", false, "info", map("status", "completed", "output", "old")));
            expect(view(Eff.await(jobs.get(job.id)))).toMatchObject(map("status", "running"));

            succeed(replacementLatch, "new");
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info()))
                    .toMatchObject(map("status", "completed", "output", "new"));
            return null;
        });
    }

    @Test
    @DisplayName("matches an external cancel to its busy period through the bound generation")
    void matchesExternalCancel() {
        T.live(() -> {
            Recovery.Subagent recovery = subagent("ses_cancel_bound_parent", "ses_cancel_bound_child", "explore",
                    "Cancelled during the busy period");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent", never())
                    .recovery(recovery).background(true)));
            long generation = Eff.await(jobs.currentGeneration(job.id)).generation();

            Eff.await(jobs.cancel(job.id));
            expect(view(Eff.await(jobs.get(job.id)))).toMatchObject(map("status", "cancelled"));
            // The cancel consumed the live entry; its matching generation still belongs to this busy period.
            expect(Eff.await(jobs.prepareSubagentReport(job.id, generation - 1)))
                    .toEqual(new Job.SubagentReportState.None());
            expect(Eff.await(jobs.prepareSubagentReport(job.id, generation)))
                    .toBeInstanceOf(Job.SubagentReportState.Reported.class);
            expect(Eff.await(jobs.prepareSubagentReport(job.id))).toEqual(new Job.SubagentReportState.None());
            return null;
        });
    }

    @Test
    @DisplayName("writes subagent outbox rows with pure SQL upserts outside the live registry")
    void writesSubagentOutboxRows() {
        T.live(() -> {
            String notificationID = SessionMessage.ID_create();
            Recovery.Subagent recovery = subagent("ses_outbox_parent", "ses_outbox_child", "explore", "Outbox report");

            Eff.await(jobs.recordSubagentReport(new Job.SubagentOutboxReport(notificationID, recovery, "completed",
                    "report body", null, 1234L)));
            expect(Eff.await(jobs.get(recovery.childSessionID()))).toBeUndefined();
            List<Job.Background> pending = Eff.await(jobs.pendingBackground());
            expect(pending).toHaveLength(1);
            expect(pending.get(0).id()).toBe(recovery.childSessionID());
            expect(pending.get(0).notificationID()).toBe(notificationID);
            expect(pending.get(0).status()).toBe("completed");
            expect(pending.get(0).output()).toBe("report body");
            expect(pending.get(0).recovery()).toEqual(recovery);

            Eff.await(jobs.recordSubagentReport(new Job.SubagentOutboxReport(notificationID, recovery, "error", null,
                    "failed", null)));
            List<Sql.Row> rows = db.selectOrdered();
            expect(rows).toHaveLength(1);
            Sql.Row row = rows.get(0);
            expect(row.notificationID()).toBe(notificationID);
            expect(row.id()).toBe(recovery.childSessionID());
            expect(row.sessionID()).toBe(recovery.parentSessionID());
            expect(row.childSessionID()).toBe(recovery.childSessionID());
            expect(row.kind()).toBe("subagent");
            expect(row.status()).toBe("error");
            expect(row.output()).toBeNull();
            expect(row.error()).toBe("failed");
            expect(row.timeCreated()).toBe(1234L);

            Eff.await(jobs.deleteBackgroundRow(notificationID));
            expect(Eff.await(jobs.pendingBackground())).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("persists a background marker before forking background work")
    void persistsMarkerBeforeForking() {
        T.live(() -> {
            String notificationID = SessionMessage.ID_create();
            Recovery.Subagent recovery = subagent("ses_atomic_parent", "ses_atomic_child", "explore", "Atomic start");
            // The row must already be durable when the run begins, not after an async handoff.
            Effect<String, Object> run = Eff.fn(() -> {
                List<Job.Background> rows = Eff.await(jobs.pendingBackground());
                return String.valueOf(rows.stream()
                        .anyMatch(row -> notificationID.equals(row.notificationID()) && "running".equals(row.status())));
            });
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent", run)
                    .recovery(recovery).notificationID(notificationID).background(true)));

            expect(job.notificationID).toBe(notificationID);
            expect(view(Eff.await(jobs.wait(Job.WaitInput.of(job.id))).info()))
                    .toMatchObject(map("status", "completed", "output", "true"));
            List<Job.Background> pending = Eff.await(jobs.pendingBackground());
            expect(pending).toHaveLength(1);
            expect(pending.get(0).notificationID()).toBe(notificationID);
            expect(pending.get(0).status()).toBe("completed");
            expect(pending.get(0).output()).toBe("true");
            Eff.await(jobs.completeBackground(notificationID));
            return null;
        });
    }

    @Test
    @DisplayName("distinguishes caller cancellation from teardown")
    void distinguishesCallerCancellationFromTeardown() {
        T.live(() -> {
            Deferred<Void, Void> cancelled = deferred();
            Job.Info explicit = Eff.await(jobs.start(Job.StartInput.of("job_explicit_cancel", "test",
                    neverEnsuring(cancelled))));
            expect(Eff.await(jobs.isCancelled(explicit.id))).toBe(false);
            Eff.await(jobs.cancel(explicit.id));
            expect(Eff.await(jobs.isCancelled(explicit.id))).toBe(true);
            withinSecond(Deferred.await(cancelled));

            Scope.Closeable owner = Scope.makeUnsafe();
            Job.Service abandoned = Job.make(db, null, owner);
            Job.Info job = Eff.await(abandoned.start(Job.StartInput.of("job_teardown_cancel", "test", never())));
            Eff.await(Scope.close(owner, Exit.void_()));
            // Scope teardown is a shutdown, not a caller cancellation: restart recovery depends on it.
            expect(Eff.await(abandoned.isCancelled(job.id))).toBe(false);
            return null;
        });
    }

    @Test
    @DisplayName("matches a creation-tick cancellation without a bound generation exactly once")
    void matchesCreationTickCancellation() {
        T.live(() -> {
            Recovery.Subagent recovery = subagent("ses_creation_parent", "ses_creation_child", "explore",
                    "Cancelled on creation");
            Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent", never())
                    .recovery(recovery).background(true)));
            Eff.await(jobs.cancel(recovery.childSessionID()));

            // The started hook never ran, so no generation was bound; the cancel still owns this period.
            expect(Eff.await(jobs.prepareSubagentReport(recovery.childSessionID())))
                    .toBeInstanceOf(Job.SubagentReportState.Reported.class);
            expect(Eff.await(jobs.prepareSubagentReport(recovery.childSessionID())))
                    .toEqual(new Job.SubagentReportState.None());
            return null;
        });
    }

    @Test
    @DisplayName("excludes settling and consumed work from running background snapshots")
    void excludesSettlingAndConsumedWork() {
        T.live(() -> {
            Deferred<Void, Void> latch = deferred();
            Recovery.Subagent recovery = subagent("ses_snapshot_parent", "ses_snapshot_child", "explore", "Snapshot work");
            Job.Info job = Eff.await(jobs.start(Job.StartInput.of(recovery.childSessionID(), "subagent",
                    after(latch, "done")).recovery(recovery).background(true)));
            String notificationID = job.notificationID;
            if (notificationID == null) throw new AssertionError("background marker missing");

            expect(Eff.await(jobs.runningBackground())).toEqual(List.of(recovery));
            expect(Eff.await(jobs.prepareSubagentReport(recovery.childSessionID())))
                    .toBeInstanceOf(Job.SubagentReportState.Reported.class);
            expect(Eff.await(jobs.runningBackground())).toEqual(List.of());

            // A settling live entry without its row must not leak back into the durable list.
            Eff.await(jobs.deleteBackgroundRow(notificationID));
            expect(Eff.await(jobs.backgroundJobs())).toEqual(List.of());

            succeed(latch, null);
            Eff.await(jobs.wait(Job.WaitInput.of(recovery.childSessionID())));
            Eff.await(jobs.completeBackground(notificationID));
            expect(Eff.await(jobs.runningBackground())).toEqual(List.of());
            return null;
        });
    }

    @Test
    @Disabled("needs: packages/core/src/database/migration/20261030054400_job.ts")
    @DisplayName("migrates legacy kv job.background/* markers into the job table")
    void migratesLegacyKvMarkers() {
        // Upstream drops the job table and replays a kv row through the job migration. The migration and the KV
        // table are not ported, so there is nothing to run here yet.
    }

    @Test
    @Disabled("needs: packages/core/src/codemode/job.ts")
    @DisplayName("a Code Mode script moved to the background sends no more progress, so no more of its changes")
    void codeModeScriptMovedToBackground() {
        // Upstream drives CodeModeJob.make and the backgroundAll path of a Code Mode script. CodeModeJob is not ported.
    }

    @Test
    @Disabled("needs: packages/core/src/codemode/job.ts")
    @DisplayName("sends no notice for a Code Mode script whose worker closed before it settled")
    void codeModeWorkerClosedBeforeSettle() {
        // Upstream drives CodeModeJob.make, CodeModeAgents.openWorker and CodeModeJob.waitBackground. Not ported.
    }

    private static Effect<String, Object> awaitingString(Deferred<String, Void> d) {
        return Eff.fn(() -> awaitDeferred(d));
    }
}
