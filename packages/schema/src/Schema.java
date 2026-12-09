package opencode.schema;

import effect4j.DateTime;
import effect4j.Option;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Upstream {@code schema/src/schema.ts} helpers (module has no namespace export; callers import by name).
 * Note: this class shares its simple name with {@code effect4j.Schema}; this file refers to effect4j's by FQN.
 */
public final class Schema {
    private Schema() {}

    public static final effect4j.Schema<Number> PositiveInt =
        effect4j.Schema.integer().check(effect4j.Schema.isGreaterThan(0));

    public static final effect4j.Schema<Number> NonNegativeInt =
        effect4j.Schema.integer().check(effect4j.Schema.isGreaterThanOrEqualTo(0));

    public static final effect4j.Schema<String> RelativePath =
        effect4j.Schema.string().branded("RelativePath").annotate("identifier", "RelativePath");

    public static final effect4j.Schema<String> AbsolutePath =
        effect4j.Schema.string().branded("AbsolutePath").annotate("identifier", "AbsolutePath");

    /**
     * Upstream {@code optional(schema)}: optional key whose decoded type allows undefined; encoding drops undefined
     * values. In the Java shim an optional key already treats absent/null as undefined.
     */
    public static <S> effect4j.Schema<S> optional(effect4j.Schema<S> schema) {
        return effect4j.Schema.optionalKey(schema);
    }

    /**
     * Upstream {@code withStatics}: attaches static members to a schema object by property redefinition. JVM objects
     * cannot be extended, so the schema is returned unchanged and statics live on the owning Java class.
     */
    public static <S> S withStatics(S schema, Map<String, Object> methods) {
        return schema;
    }

    /** Upstream {@code statics}: see {@link #withStatics}. */
    public static <S> Function<S, S> statics(Function<S, Map<String, Object>> methods) {
        return schema -> withStatics(schema, methods.apply(schema));
    }

    /** Milliseconds since epoch (finite number) <-> {@code DateTime.Utc}. */
    public static final effect4j.Schema<DateTime> DateTimeUtcFromMillis = effect4j.Schema.finite().transform(
        effect4j.Schema.<DateTime>declare((Predicate<Object>) v -> v instanceof DateTime.Utc, "DateTimeUtc"),
        (Number value) -> (Object) DateTime.makeUnsafe(value),
        (Object value) -> (Number) (Object) Long.valueOf(DateTime.toEpochMillis((DateTime) value)));
}
