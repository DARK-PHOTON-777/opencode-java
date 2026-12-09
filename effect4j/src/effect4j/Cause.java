package effect4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/// A structured failure: an ordered list of reasons (Fail / Die / Interrupt).
public final class Cause<E> {

    public sealed interface Reason<E> permits Fail, Die, Interrupt {}

    /// Typed, recoverable error.
    public record Fail<E>(E error) implements Reason<E> {}

    /// Unrecoverable defect.
    public record Die<E>(Throwable defect) implements Reason<E> {}

    /// Fiber interruption; fiberId may be null when unknown.
    public record Interrupt<E>(Long fiberId) implements Reason<E> {}

    /// Typed error produced by timeouts (`Effect.timeout`).
    public static final class TimeoutError extends RuntimeException implements Tagged {
        public TimeoutError() {
            this("Operation timed out");
        }

        public TimeoutError(String message) {
            super(message, null, false, false);
        }

        @Override
        public String _tag() {
            return "TimeoutError";
        }
    }

    /// Completion signal carried in the error channel (queues, streams).
    public record Done<A>(A value) implements Tagged {
        @Override
        public String _tag() {
            return "Done";
        }
    }

    private static final Cause<?> EMPTY = new Cause<>(List.of());

    private final List<Reason<E>> reasons;

    private Cause(List<Reason<E>> reasons) {
        this.reasons = reasons;
    }

    // ---- constructors ----

    @SuppressWarnings("unchecked")
    public static <E> Cause<E> empty() {
        return (Cause<E>) EMPTY;
    }

    public static <E> Cause<E> fail(E e) {
        return new Cause<>(List.of(new Fail<>(e)));
    }

    public static <E> Cause<E> die(Throwable t) {
        return new Cause<>(List.of(new Die<>(t)));
    }

    public static <E> Cause<E> interrupt() {
        return new Cause<>(List.of(new Interrupt<>(null)));
    }

    public static <E> Cause<E> interrupt(Long fiberId) {
        return new Cause<>(List.of(new Interrupt<>(fiberId)));
    }

    public static <E> Cause<E> fromReasons(List<Reason<E>> reasons) {
        return reasons.isEmpty() ? empty() : new Cause<>(List.copyOf(reasons));
    }

    public static <E> Cause<E> combine(Cause<E> a, Cause<E> b) {
        if (a.reasons.isEmpty()) return b;
        if (b.reasons.isEmpty()) return a;
        List<Reason<E>> l = new ArrayList<>(a.reasons);
        l.addAll(b.reasons);
        return new Cause<>(Collections.unmodifiableList(l));
    }

    public static <A> Done<A> done(A value) {
        return new Done<>(value);
    }

    public static Done<Void> done() {
        return new Done<>(null);
    }

    // ---- predicates on values ----

    public static boolean isDone(Object u) {
        return u instanceof Done;
    }

    public static boolean isTimeoutError(Object u) {
        return u instanceof TimeoutError;
    }

    // ---- accessors ----

    public List<Reason<E>> reasons() {
        return reasons;
    }

    public boolean isEmpty() {
        return reasons.isEmpty();
    }

    public boolean hasFails() {
        return reasons.stream().anyMatch(r -> r instanceof Fail);
    }

    public boolean hasDies() {
        return reasons.stream().anyMatch(r -> r instanceof Die);
    }

    public boolean hasInterrupts() {
        return reasons.stream().anyMatch(r -> r instanceof Interrupt);
    }

    /// True when non-empty and every reason is an interrupt.
    public boolean hasInterruptsOnly() {
        return !reasons.isEmpty() && reasons.stream().allMatch(r -> r instanceof Interrupt);
    }

    public static boolean hasFails(Cause<?> c) {
        return c.hasFails();
    }

    public static boolean hasDies(Cause<?> c) {
        return c.hasDies();
    }

    public static boolean hasInterrupts(Cause<?> c) {
        return c.hasInterrupts();
    }

    public static boolean hasInterruptsOnly(Cause<?> c) {
        return c.hasInterruptsOnly();
    }

    /// First typed error, if any.
    public Option<E> findErrorOption() {
        for (Reason<E> r : reasons) {
            if (r instanceof Fail<E> f) return Option.some(f.error());
        }
        return Option.none();
    }

    public static <E> Option<E> findErrorOption(Cause<E> c) {
        return c.findErrorOption();
    }

    /// First Fail error, or null (legacy accessor).
    public E failure() {
        return findErrorOption() instanceof Option.Some<E> s ? s.value() : null;
    }

    /// First defect, or null (legacy accessor).
    public Throwable defect() {
        for (Reason<E> r : reasons) {
            if (r instanceof Die<E> d) return d.defect();
        }
        return null;
    }

    public boolean isDie() {
        return hasDies();
    }

    /// Collapses to one throwable: first Fail error, else first defect, else an interruption.
    public Throwable squash() {
        for (Reason<E> r : reasons) {
            if (r instanceof Fail<E> f) {
                return f.error() instanceof Throwable t ? t : new IllegalStateException(String.valueOf(f.error()));
            }
        }
        for (Reason<E> r : reasons) {
            if (r instanceof Die<E> d) return d.defect();
        }
        for (Reason<E> r : reasons) {
            if (r instanceof Interrupt<E> i) return new Fiber.Interrupted(i.fiberId());
        }
        return new IllegalStateException("Empty cause");
    }

    public static Throwable squash(Cause<?> c) {
        return c.squash();
    }

    public String pretty() {
        if (reasons.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Reason<E> r : reasons) {
            if (sb.length() > 0) sb.append('\n');
            switch (r) {
                case Fail<E> f -> sb.append("Error: ").append(f.error());
                case Die<E> d -> {
                    sb.append(d.defect());
                    for (StackTraceElement el : d.defect().getStackTrace()) {
                        sb.append("\n    at ").append(el);
                    }
                }
                case Interrupt<E> i -> sb.append("Interrupted").append(i.fiberId() == null ? "" : " (fiber #" + i.fiberId() + ")");
            }
        }
        return sb.toString();
    }

    public static String pretty(Cause<?> c) {
        return c.pretty();
    }

    public <E2> Cause<E2> map(java.util.function.Function<E, E2> f) {
        List<Reason<E2>> out = new ArrayList<>();
        for (Reason<E> r : reasons) {
            switch (r) {
                case Fail<E> x -> out.add(new Fail<>(f.apply(x.error())));
                case Die<E> x -> out.add(new Die<>(x.defect()));
                case Interrupt<E> x -> out.add(new Interrupt<>(x.fiberId()));
            }
        }
        return fromReasons(out);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Cause<?> c && reasons.equals(c.reasons);
    }

    @Override
    public int hashCode() {
        return reasons.hashCode();
    }

    @Override
    public String toString() {
        return "Cause" + reasons;
    }
}
