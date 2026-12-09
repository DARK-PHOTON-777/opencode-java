package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as ConfigWatcher from "./watcher.js"}. */
public final class Watcher {
    private Watcher() {}

    public record Info(List<String> ignore) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.Watcher", Schema.fields(
        "ignore", optional(Schema.array(Schema.string()))));
}
