package effect4j;

/// Minimal cause: exactly one of failure / defect is non-null.
public record Cause<E>(E failure, Throwable defect) {

    public static <E> Cause<E> fail(E e) {
        return new Cause<>(e, null);
    }

    public static <E> Cause<E> die(Throwable t) {
        return new Cause<>(null, t);
    }

    public boolean isDie() {
        return defect != null;
    }
}
