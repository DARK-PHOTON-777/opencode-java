package effect4j;

import java.util.Objects;

/**
 * A tiny immutable wrapper modelling a nominal "brand" over a raw value, the Java
 * counterpart of TS {@code Brand.nominal<T>()}.
 *
 * <p>Concrete branded types in the port will typically be small records wrapping the
 * raw value (for example, a record {@code AbsolutePath(String value)}), which give
 * distinct compile-time types. {@code Brand} is the generic fallback for cases where
 * no dedicated type is worth writing. Unlike TS, there is no phantom-type machinery.
 *
 * @param <T> the wrapped value type
 */
public final class Brand<T> {

    private final T value;

    public Brand(T value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    public static <T> Brand<T> of(T value) {
        return new Brand<>(value);
    }

    public T value() {
        return value;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        return obj instanceof Brand<?> other && value.equals(other.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }
}
