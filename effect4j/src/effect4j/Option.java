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
}
