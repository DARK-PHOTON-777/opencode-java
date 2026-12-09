package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigWebSearch from "./websearch.js"}. */
public final class Websearch {
    private Websearch() {}

    /** {@code Info}: provider is "random" or a {@code WebSearch.ID}. */
    public record Info(String provider) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("ConfigWebSearch.Info", Schema.fields(
        "provider", Schema.<Object>union(
            Schema.<Object>literal("random").annotate("description",
                "Reuse a randomly selected provider until it is rate limited, then switch to another available provider."),
            opencode.schema.Websearch.ID)));

    /** {@code false | Info}. */
    public static final Schema<Object> Selection = Schema.<Object>union(Schema.<Object>literal(false), Info);
}
