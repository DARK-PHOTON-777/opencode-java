package opencode.schema.config;

import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigCompaction from "./compaction.js"}. */
public final class Compaction {
    private Compaction() {}

    public record Keep(Number tokens) implements Schema.Codec {}

    public static final Schema<Rec> Keep = Schema.clazz("Config.Compaction.Keep", Schema.fields(
        "tokens", optional(NonNegativeInt)));

    /** A share of the model's window such as "20%" or "12.5%", from 1% up to but not including 100%. */
    public static final Schema<String> Percent = Schema.string()
        .check(Schema.isPattern("^([1-9]\\d?(\\.\\d+)?)%$"))
        .annotate("identifier", "Config.Compaction.Percent");

    public record Info(Boolean auto, Boolean background, Rec keep, Object buffer) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.Compaction", Schema.fields(
        "auto", optional(Schema.bool()),
        "background", optional(Schema.bool()).annotate("description",
            "Write the summary in the background as the session nears automatic compaction, so it does not wait for one (default: true). A summary that is never used still costs tokens."),
        "keep", optional(Keep),
        "buffer", optional(Schema.<Object>union(Percent, NonNegativeInt)).annotate("description",
            "Room kept free below the model's context window before automatic compaction, as a share of the window from \"1%\" to \"99%\", such as \"20%\" to compact at 80% full. A token count is also accepted.")));
}
