package effect4j;

/// The outcome of running an effect: a value, a typed failure, or a defect.
public sealed interface Exit<A, E> permits Exit.Success, Exit.Failure, Exit.Die {

    record Success<A, E>(A value) implements Exit<A, E> {}

    /// Typed, recoverable error (the E channel).
    record Failure<A, E>(E error) implements Exit<A, E> {}

    /// Unrecoverable defect.
    record Die<A, E>(Throwable defect) implements Exit<A, E> {}

    static <A, E> Exit<A, E> succeed(A a) {
        return new Success<>(a);
    }

    static <A, E> Exit<A, E> fail(E e) {
        return new Failure<>(e);
    }

    static <A, E> Exit<A, E> die(Throwable t) {
        return new Die<>(t);
    }

    default boolean isSuccess() {
        return this instanceof Success;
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
