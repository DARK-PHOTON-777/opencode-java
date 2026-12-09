package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as ConfigFormatter from "./formatter.js"}. */
public final class Formatter {
    private Formatter() {}

    public record Entry(Boolean disabled, List<String> command, Map<String, String> environment, List<String> extensions)
        implements Schema.Codec {}

    public static final Schema<Rec> Entry = Schema.clazz("Config.Formatter.Entry", Schema.fields(
        "disabled", optional(Schema.bool()),
        "command", optional(Schema.array(Schema.string())),
        "environment", optional(Schema.record(Schema.string(), Schema.string())),
        "extensions", optional(Schema.array(Schema.string()))));

    public static final Schema<Object> Info = Schema.union(Schema.bool(), Schema.record(Schema.string(), Entry));
}
