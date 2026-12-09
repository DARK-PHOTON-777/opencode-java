package effect4j;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * An optional value, mirroring the TypeScript {@code Option} type so that ported code
 * reads like the original. Either {@link Some} (holds a non-null value) or {@link None}.
 */
public sealed interface Option<A> permits Option.Some, Option.None {

    /** A present value. The value is never null. */
    record Some<A>(A value) implements Option<A> {
        public Some {
            Objects.requireNonNull(value, "Some value must not be null; use Option.none()");
        }

        @Override
        public String toString() {
            return "Some(" + value + ")";
        }
    }

    /** An absent value. Use {@link Option#none()} to obtain the shared instance. */
    final class None<A> implements Option<A> {
        private static final None<?> INSTANCE = new None<>();

        private None() {
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof None<?>;
        }

        @Override
        public int hashCode() {
            return 0;
        }

        @Override
        public String toString() {
            return "None";
        }
    }

    // ---------------------------------------------------------------- factories

    static <A> Option<A> some(A a) {
        return new Some<>(a);
    }

    @SuppressWarnings("unchecked")
    static <A> Option<A> none() {
        return (Option<A>) (Option<?>) None.INSTANCE;
    }

    static <A> Option<A> fromNullable(A a) {
        return a == null ? none() : some(a);
    }

    // ---------------------------------------------------------------- queries

    default boolean isSome() {
        return this instanceof Some<A>;
    }

    default boolean isNone() {
        return this instanceof None<A>;
    }

    /** Mirrors TS {@code Option.getOrUndefined}: the value, or {@code null} for none. */
    default A getOrNull() {
        return switch (this) {
            case Some<A> s -> s.value();
            case None<A> n -> null;
        };
    }

    default A getOrElse(Supplier<A> fallback) {
        return switch (this) {
            case Some<A> s -> s.value();
            case None<A> n -> fallback.get();
        };
    }

    default Optional<A> toOptional() {
        return switch (this) {
            case Some<A> s -> Optional.of(s.value());
            case None<A> n -> Optional.empty();
        };
    }

    // ---------------------------------------------------------------- combinators

    /**
     * Maps the contained value. A {@code null} result from {@code f} yields none,
     * since {@link Some} cannot hold null.
     */
    default <B> Option<B> map(Function<A, B> f) {
        return switch (this) {
            case Some<A> s -> Option.fromNullable(f.apply(s.value()));
            case None<A> n -> Option.none();
        };
    }

    default <B> Option<B> flatMap(Function<A, Option<B>> f) {
        return switch (this) {
            case Some<A> s -> f.apply(s.value());
            case None<A> n -> Option.none();
        };
    }

    @FunctionalInterface
    interface ThrowingFunction<A, B> {
        B apply(A a) throws Throwable;
    }

    // ---------------------------------------------------------------- module-style statics
    // NB: these share names with the instance methods; avoid `Option::isSome`-style method refs.

    static <A> boolean isSome(Option<A> o) { return o.isSome(); }

    static <A> boolean isNone(Option<A> o) { return o.isNone(); }

    static <A> A getOrUndefined(Option<A> o) { return o.getOrNull(); }

    static <A> A getOrElse(Option<A> o, Supplier<A> fallback) { return o.getOrElse(fallback); }

    static <A, B> Option<B> map(Option<A> o, Function<A, B> f) { return o.map(f); }

    static <A, B> Option<B> flatMap(Option<A> o, Function<A, Option<B>> f) { return o.flatMap(f); }

    static <A> Option<A> fromNullishOr(A a) { return fromNullable(a); }

    static <A> Option<A> fromUndefinedOr(A a) { return fromNullable(a); }

    static <A> A getOrThrow(Option<A> o) {
        return getOrThrowWith(o, () -> new java.util.NoSuchElementException("getOrThrow called on a None"));
    }

    static <A> A getOrThrowWith(Option<A> o, Supplier<? extends RuntimeException> onNone) {
        if (o instanceof Some<A> s) return s.value();
        throw onNone.get();
    }

    static <A> boolean exists(Option<A> o, java.util.function.Predicate<A> p) {
        return o instanceof Some<A> s && p.test(s.value());
    }

    static <A> Option<A> filter(Option<A> o, java.util.function.Predicate<A> p) {
        return exists(o, p) ? o : none();
    }

    static <A, B> B match(Option<A> o, Supplier<B> onNone, Function<A, B> onSome) {
        return o instanceof Some<A> s ? onSome.apply(s.value()) : onNone.get();
    }

    static <A> java.util.List<A> toArray(Option<A> o) {
        return o instanceof Some<A> s ? java.util.List.of(s.value()) : java.util.List.of();
    }

    /// Wraps a throwing function: exceptions become none.
    static <A, B> Function<A, Option<B>> liftThrowable(ThrowingFunction<A, B> f) {
        return a -> {
            try {
                return fromNullable(f.apply(a));
            } catch (Throwable t) {
                return none();
            }
        };
    }

    /// All-some -> some(list); otherwise none.
    static <A> Option<java.util.List<A>> all(Iterable<Option<A>> os) {
        java.util.List<A> out = new java.util.ArrayList<>();
        for (Option<A> o : os) {
            if (o instanceof Some<A> s) out.add(s.value());
            else return none();
        }
        return some(out);
    }
}
