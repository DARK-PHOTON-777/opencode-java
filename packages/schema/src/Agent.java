package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Agent from "./agent.js"}.
 * Statics: {@code Info.default(id)} -> {@link #Info_default}.
 * {@code Event = { Updated, Definitions }} -> {@link #Event_Updated} / {@link #Event_Definitions}.
 */
public final class Agent {
    private Agent() {}

    private static final Event.Definition Updated = Event.ephemeral("agent.updated", Map.of());

    public static final Schema<String> ID = Schema.string().branded("Agent.ID").annotate("identifier", "Agent.ID");

    public static final Schema<String> Name = Schema.string().branded("Agent.Name");

    public static final Schema<String> Color = Schema.string().annotate("identifier", "Agent.Color");

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "name", Name,
            "model", opencode.schema.Schema.optional(Model.Ref),
            "request", Provider.Request,
            "system", opencode.schema.Schema.optional(Schema.string()),
            /*
             * Added to the default prompt while the agent is selected, without replacing it like `system`. A string is
             * introduced as this agent's instructions, and core tells the model when they stop applying.
             * `{ selected, unselected }` sends both texts exactly as written: `selected` while the agent is selected,
             * `unselected` once when the session switches away.
             */
            "instructions", opencode.schema.Schema.optional(Schema.<Object>union(
                Schema.string(),
                Schema.struct("selected", Schema.string(), "unselected", Schema.string()))),
            "description", opencode.schema.Schema.optional(Schema.string()),
            "mode", Schema.literals("subagent", "primary", "all"),
            "hidden", Schema.bool(),
            "color", opencode.schema.Schema.optional(Color),
            "steps", opencode.schema.Schema.optional(opencode.schema.Schema.PositiveInt),
            "permissions", Permission.Ruleset)
        .annotate("identifier", "Agent.Info");

    /** Upstream statics {@code Info.default}. */
    public static Rec Info_default(String id) {
        return Rec.of(
            "id", id,
            "name", id,
            "request", Rec.of("settings", Rec.EMPTY, "headers", Rec.EMPTY, "body", Rec.EMPTY),
            "mode", "primary",
            "hidden", false,
            "permissions", List.of(
                Rec.of("action", "*", "resource", "*", "effect", "allow"),
                Rec.of("action", "read", "resource", "*.env", "effect", "ask"),
                Rec.of("action", "read", "resource", "*.env.*", "effect", "ask"),
                Rec.of("action", "read", "resource", "*.env.example", "effect", "allow")));
    }

    public static final Event.Definition Event_Updated = Updated;
    public static final List<Event.Definition> Event_Definitions = Event.inventory(Updated);
}
