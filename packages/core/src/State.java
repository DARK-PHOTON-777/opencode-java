package opencode.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Cause;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Scope;
import effect4j.UninterruptibleMask;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Port of core/src/state.ts (namespace {@code State}).
 *
 * <p>A synchronous, replayable edit to the current domain state. Domain editors expose readable and writable state
 * while preserving concise plugin/config code. Transforms synchronously rebuild derived state.
 *
 * <p>Notes: errors are typed {@code Object} (upstream {@code never}); {@code Effect.withSpan}/{@code annotateCurrentSpan}
 * have no counterpart in effect4j and are omitted; {@code uninterruptibleMask} comes from the
 * {@code effect4j.UninterruptibleMask} shim.
 */
public final class State {
    private State() {}

    /** A transform callback: runs synchronously against the editor and may throw. */
    @FunctionalInterface
    public interface TransformCallback<Editor> {
        void run(Editor editor) throws Throwable;
    }

    /** Upstream {@code MakeEditor<State, Editor>} = {@code (state) => Editor}. */
    @FunctionalInterface
    public interface MakeEditor<S, Editor> extends Function<S, Editor> {}

    public record Registration(Effect<Void, Object> dispose) {}

    /** Registers a scoped transform. Closing the owning Scope removes the transform and invalidates the value. */
    @FunctionalInterface
    public interface Transform<Editor> {
        Effect<Registration, Object> apply(TransformCallback<Editor> transform);
    }

    /** Invalidates the current value after captured inputs change and notifies like a registration would. */
    @FunctionalInterface
    public interface Reload {
        Effect<Void, Object> apply();
    }

    public interface Transformable<Editor> {
        /** Upstream property {@code transform}. */
        Effect<Registration, Object> transform(TransformCallback<Editor> transform);

        /** Upstream property {@code reload}. */
        Effect<Void, Object> reload();
    }

    public record Failure(String state, Object cause) {}

    /** {@code report(failure, refresh)} */
    @FunctionalInterface
    public interface Report extends BiConsumer<Failure, Effect<Void, Object>> {}

    abstract static class GroupedRegistration {
        final Effect<Void, Object> notify;

        GroupedRegistration(Effect<Void, Object> notify) {
            this.notify = notify;
        }

        abstract boolean remove();
    }

    static final class RegistrationGroup {
        boolean failed;
        final Set<GroupedRegistration> registrations = new LinkedHashSet<>();
        final Report report;

        RegistrationGroup(Report report) {
            this.report = report;
        }
    }

    static final class Batch {
        volatile boolean active;
        final boolean shutdown;
        final Set<Effect<Void, Object>> notifications = new LinkedHashSet<>();

        Batch(boolean active, boolean shutdown) {
            this.active = active;
            this.shutdown = shutdown;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Class<Optional<T>> optionalClass() {
        return (Class<Optional<T>>) (Class<?>) Optional.class;
    }

    private static final Context.Reference<Optional<RegistrationGroup>> CURRENT_GROUP =
            Context.Reference.of("@opencode/State/CurrentGroup", State.<RegistrationGroup>optionalClass(), Optional::empty);

    private static final Context.Reference<Optional<Batch>> CURRENT_BATCH =
            Context.Reference.of("@opencode/State/CurrentBatch", State.<Batch>optionalClass(), Optional::empty);

    /** The function returned by {@link #group}: provides the group to an effect. */
    public static final class Grouped {
        private final RegistrationGroup group;

        private Grouped(RegistrationGroup group) {
            this.group = group;
        }

        public <A, E> Effect<A, E> apply(Effect<A, E> effect) {
            return Effect.provideService(effect, CURRENT_GROUP, Optional.of(group));
        }
    }

    /**
     * Groups registrations without coupling State to plugin identity or asynchronous cleanup. A failed group is
     * detached synchronously; its supervisor must run refresh and close its scope.
     */
    public static Grouped group(Report report) {
        return new Grouped(new RegistrationGroup(report));
    }

    private static void disable(RegistrationGroup group, Failure failure) {
        if (group.failed) return;
        group.failed = true;
        Set<Effect<Void, Object>> notifications = new LinkedHashSet<>();
        for (GroupedRegistration registration : new ArrayList<>(group.registrations)) {
            registration.remove();
            notifications.add(registration.notify);
        }
        group.report.accept(failure, Effect.forEachDiscard(notifications, n -> n));
    }

    /** Coalesces notifications until the effect completes. Reads inside stay fresh; nothing is rolled back. */
    public static <A, E> Effect<A, E> batch(Effect<A, E> effect) {
        return run(effect, false);
    }

    /** Runs the effect as shutdown: States changed inside it close permanently and never notify again. */
    public static <A, E> Effect<A, E> shutdown(Effect<A, E> effect) {
        return run(effect, true);
    }

    private static <A, E> Effect<A, E> fromExit(Exit<A, E> exit) {
        return ctx -> exit;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <A, E> Effect<A, E> run(Effect<A, E> effect, boolean shutdown) {
        return UninterruptibleMask.uninterruptibleMask(restore -> Eff.<A, E>gen(() -> {
            Optional<Batch> current = Eff.await(CURRENT_BATCH.<E>asEffect());
            if (current.isPresent() && current.get().active && !shutdown) return Eff.await(restore.apply(effect));
            Batch batch = new Batch(true, shutdown);
            Effect<A, E> provided = Effect.provideService(effect, CURRENT_BATCH, Optional.of(batch));
            Exit<A, E> exit = Eff.await(restore.apply(provided).<E>exit());
            batch.active = false;
            // A shutdown batch never collects notifications: changed() closes the State instead.
            List<Effect<Void, Object>> pending = new ArrayList<>(batch.notifications);
            List<Exit<Void, Object>> notifications =
                    Eff.await(Effect.forEach(pending, notify -> restore.apply(notify).<Object>exit()));
            // Aggregate ordinary failures across domains, while allowing cancellation to stop observer work.
            List all = new ArrayList();
            all.add(exit);
            all.addAll(notifications);
            Exit<Void, Object> aggregate = Exit.asVoidAll((Iterable) all);
            Eff.await(fromExit(aggregate));
            return Eff.await(fromExit(exit));
        }));
    }

    /**
     * A {@code notify} body that runs resource reconciliation in the owning layer's FiberSet and awaits it, so work
     * queued behind the layer's locks is interrupted with the layer. That interruption is not a failure.
     */
    public static Effect<Void, Object> reconcile(
            Scope root, Function<Effect<Void, Object>, Fiber<Void, Object>> fork, Supplier<Effect<Void, Object>> work) {
        return Eff.<Void, Object>gen(() -> {
            Exit<Void, Object> exit = Eff.await(Fiber.<Void, Object, Object>await(fork.apply(work.get())));
            if (!exit.isSuccess() && root.isClosed() && Cause.hasInterruptsOnly(exit.cause())) return null;
            Eff.await(fromExit(exit));
            return null;
        });
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Runs {@code notify} only when the serialized projection of {@code project(state)} differs from the last notified
     * value. The first notification always runs so a freshly booted Location announces its current catalog even when
     * empty. A null projection serializes to the empty string (upstream {@code undefined}).
     */
    public static <S> Function<S, Effect<Void, ?>> changes(
            Function<S, Object> project, Function<S, Effect<Void, ?>> notify) {
        String[] published = new String[1];
        return state -> Effect.<Void, Object>suspend(() -> {
            String next;
            try {
                Object projected = project.apply(state);
                next = projected == null ? "" : MAPPER.writeValueAsString(projected);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
            synchronized (published) {
                if (next.equals(published[0])) return Effect.void_();
                published[0] = next;
            }
            @SuppressWarnings("unchecked")
            Effect<Void, Object> n = (Effect<Void, Object>) notify.apply(state);
            return n;
        });
    }

    /** Upstream {@code inherit}: captures the current batch so the returned function can re-provide it. */
    public static Effect<Inherited, Object> inherit() {
        return Eff.fnUntraced(() -> new Inherited(Eff.await(CURRENT_BATCH.<Object>asEffect())));
    }

    public static final class Inherited {
        private final Optional<Batch> batch;

        private Inherited(Optional<Batch> batch) {
            this.batch = batch;
        }

        public <A, E> Effect<A, E> apply(Effect<A, E> effect) {
            return Effect.provideService(effect, CURRENT_BATCH, batch);
        }
    }

    /**
     * @param name optional (null = anonymous)
     * @param initial creates the empty base value for every rebuild
     * @param editor wraps mutable state in a domain-specific editor API
     * @param notify_ upstream {@code notify} (renamed: clashes with Object.notify); optional; observes the freshly rebuilt value outside the read path. Every registration, disposal,
     *     or reload notifies once it is applied; a batch coalesces them into one notification at its end.
     */
    public record Options<S, Editor>(
            String name, Supplier<S> initial, Function<S, Editor> editor, Function<S, Effect<Void, ?>> notify_) {
        public Options(Supplier<S> initial, Function<S, Editor> editor) {
            this(null, initial, editor, null);
        }

        public Options(Supplier<S> initial, Function<S, Editor> editor, Function<S, Effect<Void, ?>> notify_) {
            this(null, initial, editor, notify_);
        }
    }

    public interface Interface<S, Editor> extends Transformable<Editor> {
        /** Rebuilds synchronously when transforms changed since the last read; callers may retain what they read. */
        S get();

        /** Marks a changed read-time dependency without scheduling another notification. */
        void invalidate();

        /** Changes synchronously, including batched edits and grouped-registration removal. */
        int revision();
    }

    public static <S, Editor> Interface<S, Editor> create(Supplier<S> initial, Function<S, Editor> editor) {
        return create(new Options<>(initial, editor));
    }

    public static <S, Editor> Interface<S, Editor> create(
            Supplier<S> initial, Function<S, Editor> editor, Function<S, Effect<Void, ?>> notify) {
        return create(new Options<>(initial, editor, notify));
    }

    private static final class TransformEntry<Editor> {
        final TransformCallback<Editor> run;
        final RegistrationGroup group;

        TransformEntry(TransformCallback<Editor> run, RegistrationGroup group) {
            this.run = run;
            this.group = group;
        }
    }

    public static <S, Editor> Interface<S, Editor> create(Options<S, Editor> options) {
        return new Impl<>(options);
    }

    private static final class Impl<S, Editor> implements Interface<S, Editor> {
        private final Options<S, Editor> options;
        private final Object lock = new Object();
        private S state;
        private final Set<TransformEntry<Editor>> transforms = new LinkedHashSet<>();
        private boolean dirty;
        private boolean closed;
        private int version;
        private final Effect<Void, Object> notify;
        private final Effect<Void, Object> changed;

        Impl(Options<S, Editor> options) {
            this.options = options;
            this.state = options.initial().get();
            // One stable value per State, so a batch's notification Set holds it at most once.
            this.notify = Eff.<Void, Object>gen(() -> {
                if (closed) return null;
                S value = get();
                if (options.notify_() != null) Eff.await(options.notify_().apply(value));
                return null;
            });
            this.changed = UninterruptibleMask.uninterruptibleMask(restore -> Eff.<Void, Object>gen(() -> {
                if (closed) return null;
                invalidate();
                Optional<Batch> batch = Eff.await(CURRENT_BATCH.<Object>asEffect());
                if (batch.isPresent() && batch.get().active) {
                    if (batch.get().shutdown) {
                        closed = true;
                        return null;
                    }
                    batch.get().notifications.add(notify);
                    return null;
                }
                Eff.await(restore.apply(notify));
                return null;
            }));
        }

        private String stateName() {
            return options.name() != null ? options.name() : "anonymous";
        }

        @Override
        public void invalidate() {
            synchronized (lock) {
                dirty = true;
                version++;
            }
        }

        @Override
        public int revision() {
            return version;
        }

        @Override
        public S get() {
            synchronized (lock) {
                if (closed || !dirty) return state;
                while (true) {
                    int started = version;
                    S next = options.initial().get();
                    Editor editor = options.editor().apply(next);
                    for (TransformEntry<Editor> transform : new ArrayList<>(transforms)) {
                        try {
                            transform.run.run(editor);
                        } catch (Throwable cause) {
                            if (transform.group == null) throw sneaky(cause);
                            disable(transform.group, new Failure(stateName(), cause));
                        }
                        // A nested read can disable a group that already contributed to this candidate.
                        if (version != started) break;
                    }
                    if (version != started) continue;
                    // Ungrouped failures still propagate; grouped failures restart from a fresh candidate.
                    state = next;
                    dirty = false;
                    return state;
                }
            }
        }

        @SuppressWarnings("unchecked")
        private static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T {
            throw (T) t;
        }

        @Override
        public Effect<Registration, Object> transform(TransformCallback<Editor> update) {
            return Eff.<Registration, Object>fn("State.transform", () -> {
                Scope scope = Eff.await(Effect.<Scope, Object>service(Scope.TAG));
                RegistrationGroup group = Eff.await(CURRENT_GROUP.<Object>asEffect()).orElse(null);
                if (group != null && group.failed) return new Registration(Effect.void_());
                return Eff.await(Effect.uninterruptible(Eff.<Registration, Object>gen(() -> {
                    TransformEntry<Editor> transform = new TransformEntry<>(update, group);
                    GroupedRegistration registration = new GroupedRegistration(changed) {
                        @Override
                        boolean remove() {
                            synchronized (lock) {
                                if (!transforms.remove(transform)) return false;
                            }
                            if (group != null) group.registrations.remove(this);
                            invalidate();
                            return true;
                        }
                    };
                    Effect<Void, Object> dispose = Effect.uninterruptible(
                            Effect.<Void, Object>suspend(() -> registration.remove() ? changed : Effect.void_()));
                    synchronized (lock) {
                        transforms.add(transform);
                    }
                    if (group != null) group.registrations.add(registration);
                    Eff.await(scope.<Object>addFinalizerEffect(dispose));
                    Eff.await(changed);
                    return new Registration(dispose);
                })));
            });
        }

        @Override
        public Effect<Void, Object> reload() {
            return changed;
        }
    }
}
