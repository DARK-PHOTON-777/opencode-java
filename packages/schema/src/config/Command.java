package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigCommand from "./command.js"}. */
public final class Command {
    private Command() {}

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    /** {@code Config.Command} class schema ({@code Info} is its decoded {@link Rec}). */
    public static final Schema<Rec> Info = Schema.clazz("Config.Command", Schema.fields(
        "template", Schema.string(),
        "description", optional(Schema.string()),
        "agent", optional(Schema.string()),
        "model", optional(Model.Selection),
        "subagent", optional(Schema.bool()),
        "subtask", optional(Schema.<Boolean>bool().annotate("description", "Deprecated alias for subagent."))));
}
