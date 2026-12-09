package opencode.schema.config;

import effect4j.Option;
import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigAgent from "./agent.js"}. */
public final class Agent {
    private Agent() {}

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    public static final Schema<String> Color = Schema.<String>string().check(Schema.isPattern("^#[0-9a-fA-F]{6}$"));

    /** {@code Config.Agent} class schema ({@code Info} is its decoded {@link Rec}). */
    public static final Schema<Rec> Info = Schema.clazz("Config.Agent", Schema.fields(
        "model", optional(Model.Selection),
        "request", optional(Provider.Request),
        "system", optional(Schema.string()),
        "description", optional(Schema.string()),
        "mode", optional(Schema.literals("subagent", "primary", "all")),
        "hidden", optional(Schema.bool()),
        // An unsupported color, such as a V1 theme name, should not drop the whole agent.
        "color", optional(Color.pipe(Schema.<String>catchDecoding(issue -> Option.<String>none()))),
        "steps", optional(opencode.schema.Schema.PositiveInt),
        "disabled", optional(Schema.bool()),
        "permissions", optional(opencode.schema.Permission.Ruleset)));
}
