package effect4j;

import java.util.ArrayList;
import java.util.List;

/// The outcome of running an effect: a value, a typed failure, or a defect.
/// Interruption is modelled as a Die whose defect is a {@link Fiber.Interrupted}; a multi-reason
/// cause is a Die whose defect is a {@link CauseException}.
public sealed interface Exit<A, E> permits Exit.Success, Exit.Failure, Exit.Die {

    record Success<A, E>(A value) implements Exit<A, E> {}

    /// Typed, recoverable error (the E channel).
    record Failure<A, E>(E error) implements Exit<A, E> {}

    /// Unrecoverable defect (or interruption, see class doc).
    record Die<A, E>(Throwable defect) implements Exit<A, E> {}

    /// Carrier for a composite Cause inside a Die.
    final class CauseException extends RuntimeException {
        private final transient Cause<?> cause;

        public CauseException(Cause<?> cause) {
            super(cause.pretty(), null, false, false);
            this.cause = cause;
        }

        public Cause<?> cause() {
            return cause;
        }
    }

    static <A, E> Exit<A, E> succeed(A a) {
        return new Success<>(a);
    }

    static <A, E> Exit<A, E> fail(E e) {
        return new Failure<>(e);
    }

    static <A, E> Exit<A, E> die(Throwable t) {
        return new Die<>(t);
    }

    static <A, E> Exit<A, E> interrupt() {
        return new Die<>(new Fiber.Interrupted(null));
    }

    static <A, E> Exit<A, E> interrupt(Long fiberId) {
        return new Die<>(new Fiber.Interrupted(fiberId));
    }

    /// `Exit.void`
    static <E> Exit<Void, E> void_() {
        return new Success<>(null);
    }

    static <E> Exit<Void, E> unit() {
        return void_();
    }

    @SuppressWarnings("unchecked")
    static <A, E> Exit<A, E> failCause(Cause<E> cause) {
        List<Cause.Reason<E>> rs = cause.reasons();
        if (rs.size() == 1) {
            return switch (rs.get(0)) {
                case Cause.Fail<E> f -> fail(f.error());
                case Cause.Die<E> d -> die(d.defect());
                case Cause.Interrupt<E> i -> interrupt(i.fiberId());
            };
        }
        if (rs.isEmpty()) return interrupt();
        return die(new CauseException(cause));
    }

    default boolean isSuccess() {
        return this instanceof Success;
    }

    default boolean isFailure() {
        return !(this instanceof Success);
    }

    /// The cause of a non-success exit (empty for Success).
    @SuppressWarnings("unchecked")
    default Cause<E> cause() {
        return switch (this) {
            case Success<A, E> s -> Cause.empty();
            case Failure<A, E> f -> Cause.fail(f.error());
            case Die<A, E> d -> {
                if (d.defect() instanceof Fiber.Interrupted i) yield Cause.interrupt(i.fiberId());
                if (d.defect() instanceof CauseException ce) yield (Cause<E>) ce.cause();
                yield Cause.die(d.defect());
            }
        };
    }

    default boolean hasInterrupts() {
        return cause().hasInterrupts();
    }

    default boolean isInterrupted() {
        return cause().hasInterruptsOnly();
    }

    default Option<E> findErrorOption() {
        return cause().findErrorOption();
    }

    default Exit<Void, E> asVoid() {
        return this instanceof Success ? void_() : retype(this);
    }

    static boolean isSuccess(Exit<?, ?> e) {
        return e.isSuccess();
    }

    static boolean isFailure(Exit<?, ?> e) {
        return e.isFailure();
    }

    static boolean hasInterrupts(Exit<?, ?> e) {
        return e.hasInterrupts();
    }

    static <E> Option<E> findErrorOption(Exit<?, E> e) {
        return e.findErrorOption();
    }

    /// Succeeds with void if every exit succeeded, else a failure combining all causes.
    static <A, E> Exit<Void, E> asVoidAll(Iterable<? extends Exit<A, E>> exits) {
        Cause<E> acc = Cause.empty();
        for (Exit<A, E> e : exits) {
            if (!(e instanceof Success)) acc = Cause.combine(acc, e.cause());
        }
        return acc.isEmpty() ? void_() : failCause(acc);
    }

    /// Returns the value on Success; throws on Failure or Die.
    default A getOrThrow() {
        return switch (this) {
            case Success<A, E> s -> s.value();
            case Failure<A, E> f -> {
                Object err = f.error();
                String msg = "Effect failed: " + err;
                throw err instanceof Throwable t ? new RuntimeException(msg, t) : new RuntimeException(msg);
            }
            case Die<A, E> d -> throw Eff.unchecked(d.defect());
        };
    }

    /// Re-types a non-success exit (Failure/Die carry no A, so this is safe).
    @SuppressWarnings("unchecked")
    static <A, B, E> Exit<B, E> retype(Exit<A, E> ex) {
        if (ex instanceof Success) {
            throw new IllegalStateException("cannot retype a Success");
        }
        return (Exit<B, E>) ex;
    }
}
