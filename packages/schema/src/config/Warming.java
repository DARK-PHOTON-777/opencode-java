package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Duration;
import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigWarming from "./warming.js"}. */
public final class Warming {
    private Warming() {}

    /** Upstream {@code Schema.DurationFromString}: a duration string such as "30 minutes" <-> {@link Duration}. */
    public static final Schema<Duration> DurationFromString = Schema.string().transform(
        Schema.<Duration>declare(v -> v instanceof Duration, "Duration"),
        (String s) -> (Object) Duration.fromInputUnsafe(s),
        (Object d) -> Duration.format((Duration) d));

    public record Info(String prompt, Object interval, Duration duration) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.Warming", Schema.fields(
        "prompt", optional(Schema.string()).annotate("description", "Prompt sent for keep-alive requests"),
        "interval", optional(Schema.<Object>union(Schema.literal("auto"), DurationFromString)).annotate("description",
            "Idle time between keep-alive requests (default: \"auto\"). \"auto\" uses 90% of the model's cache.ttl, or 4 minutes when it has none."),
        "duration", optional(DurationFromString).annotate("description",
            "Time after the last active request to keep a session warm (default: \"30 minutes\")")));

    /** Upstream {@code Warming}: {@code boolean | Info}. */
    public static final Schema<Object> Warming = Schema.union(Schema.bool(), Info);
}
