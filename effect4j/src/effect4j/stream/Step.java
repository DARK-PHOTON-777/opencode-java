package effect4j.stream;

/// One result of pulling a stream: an element, normal end, typed failure, or defect.
public sealed interface Step<A, E> {
    record Emit<A, E>(A value) implements Step<A, E> {}

    record End<A, E>() implements Step<A, E> {}

    record Fail<A, E>(E error) implements Step<A, E> {}

    record Die<A, E>(Throwable defect) implements Step<A, E> {}

    @SuppressWarnings("rawtypes")
    End END = new End();

    @SuppressWarnings("unchecked")
    static <A, E> Step<A, E> end() {
        return (Step<A, E>) END;
    }

    static <A, E> Step<A, E> emit(A a) {
        return new Emit<>(a);
    }

    static <A, E> Step<A, E> fail(E e) {
        return new Fail<>(e);
    }

    static <A, E> Step<A, E> die(Throwable t) {
        return new Die<>(t);
    }

    /// Re-types a non-Emit step (End/Fail/Die carry no A).
    @SuppressWarnings("unchecked")
    static <A, B, E> Step<B, E> retype(Step<A, E> s) {
        if (s instanceof Emit) throw new IllegalStateException("cannot retype Emit");
        return (Step<B, E>) s;
    }

    @SuppressWarnings("unchecked")
    static <A, E, E2> Step<A, E2> retypeError(Step<A, E> s) {
        if (s instanceof Fail) throw new IllegalStateException("cannot retype Fail");
        return (Step<A, E2>) s;
    }
}
