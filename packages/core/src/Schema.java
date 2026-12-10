package opencode.core;

import java.util.Map;
import java.util.function.Function;

/**
 * Port of core/src/schema.ts: re-exports the shared schema values from {@code @opencode/schema/schema}.
 * Upstream {@code DeepMutable<T>} is a type-level helper with no runtime value; it has no Java counterpart
 * (Java generics cannot strip mutability), so it is intentionally not ported.
 */
public final class Schema {
    private Schema() {}

    public static final effect4j.Schema<String> AbsolutePath = opencode.schema.Schema.AbsolutePath;
    public static final effect4j.Schema<effect4j.DateTime> DateTimeUtcFromMillis = opencode.schema.Schema.DateTimeUtcFromMillis;
    public static final effect4j.Schema<Number> NonNegativeInt = opencode.schema.Schema.NonNegativeInt;
    public static final effect4j.Schema<Number> PositiveInt = opencode.schema.Schema.PositiveInt;
    public static final effect4j.Schema<String> RelativePath = opencode.schema.Schema.RelativePath;

    public static <S> effect4j.Schema<S> optional(effect4j.Schema<S> schema) {
        return opencode.schema.Schema.optional(schema);
    }

    public static <S> Function<S, S> statics(Function<S, Map<String, Object>> methods) {
        return opencode.schema.Schema.statics(methods);
    }
}
