package effect4j;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/// Effect `Data` helpers. Tagged enums are sealed interfaces of records implementing Tagged.
public final class Data {
    private Data() {}

    /// Marker: a member of a tagged union (`TaggedEnum`).
    public interface TaggedEnum extends Tagged {}

    /// Runtime helpers for a tagged union (`Data.taggedEnum<...>()`).
    public static final class TaggedEnumOps<T extends Tagged> {
        /// `$is(tag)`
        public Predicate<T> $is(String tag) {
            return v -> v != null && tag.equals(v._tag());
        }

        /// `$match(value, cases)`; throws if no case matches.
        public <R> R $match(T value, Map<String, Function<T, R>> cases) {
            Function<T, R> f = cases.get(value._tag());
            if (f == null) throw new IllegalArgumentException("No case for tag " + value._tag());
            return f.apply(value);
        }
    }

    public static <T extends Tagged> TaggedEnumOps<T> taggedEnum() {
        return new TaggedEnumOps<>();
    }

    /// Base for `Data.TaggedError("Name")`: an Exception carrying `_tag`, usable as a typed failure.
    public static class TaggedError extends RuntimeException implements Tagged {
        private final String tag;

        public TaggedError(String tag) {
            this(tag, null, null);
        }

        public TaggedError(String tag, String message) {
            this(tag, message, null);
        }

        public TaggedError(String tag, String message, Throwable cause) {
            super(message, cause);
            this.tag = tag;
        }

        @Override
        public String _tag() {
            return tag;
        }

        @Override
        public String toString() {
            return getMessage() == null ? tag : tag + ": " + getMessage();
        }
    }

    /// Immutable copy (structural equality via Map.equals).
    public static <K, V> Map<K, V> struct(Map<K, V> m) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(m));
    }
}
