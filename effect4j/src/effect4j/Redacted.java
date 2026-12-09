package effect4j;

import java.util.Objects;

/// Wraps a secret so it cannot leak through toString/logging.
public final class Redacted<A> {
    private final A value;
    private final String label;

    private Redacted(A value, String label) {
        this.value = value;
        this.label = label;
    }

    public static <A> Redacted<A> make(A value) {
        return new Redacted<>(value, null);
    }

    public static <A> Redacted<A> make(A value, String label) {
        return new Redacted<>(value, label);
    }

    public static <A> A value(Redacted<A> r) {
        return r.value;
    }

    public static boolean isRedacted(Object o) {
        return o instanceof Redacted<?>;
    }

    public static <A> Redacted<A> wipeUnsafe(Redacted<A> r) {
        return new Redacted<>(null, r.label);
    }

    @Override
    public String toString() {
        return label == null ? "<redacted>" : "<redacted:" + label + ">";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Redacted<?> r && Objects.equals(r.value, value);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(value);
    }
}
