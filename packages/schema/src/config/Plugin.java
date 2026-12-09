package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as ConfigPlugin from "./plugin.js"}. */
public final class Plugin {
    private Plugin() {}

    /** Field {@code package} is a Java keyword upstream-named; JSON key is unchanged. */
    public record Entry(String package_, Map<String, Object> options) implements Schema.Codec {}

    public static final Schema<Rec> Entry = Schema.clazz("Config.Plugin.Entry", Schema.fields(
        "package", Schema.string(),
        "options", optional(Schema.record(Schema.string(), Schema.unknown()))));

    /** {@code string | Entry}. */
    public static final Schema<Object> Plugin = Schema.union(Schema.string(), Entry);

    public static final Schema<List<Object>> Plugins = Schema.array(Plugin);
}
