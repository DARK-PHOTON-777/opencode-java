package opencode.core.v1.config;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Port of v1/config/agent.ts (namespace {@code ConfigAgentV1}). {@code Info} decodes to a {@link Rec}; the upstream
 * {@code decodeTo} normalization ({@link #normalize}) folds legacy keys into {@code options} and {@code permission}.
 */
public final class Agent {
    private Agent() {}

    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");

    private static final Schema<Object> Color = Schema.union(
            Schema.string().check(Schema.isPattern(HEX)),
            Schema.literals("primary", "secondary", "accent", "success", "warning", "error", "info"));

    private static final Map<String, Schema<?>> FIELDS = Schema.fields(
            "model", Schema.optional(Schema.string()),
            "variant", Schema.optional(Schema.string()).annotate("description",
                    "Default model variant for this agent (applies only when using the agent's configured model)."),
            "temperature", Schema.optional(Schema.finite()),
            "top_p", Schema.optional(Schema.finite()),
            "prompt", Schema.optional(Schema.string()),
            "tools", Schema.optional(Permission.Entries(Schema.bool())).annotate("description",
                    "@deprecated Use 'permission' field instead"),
            "disable", Schema.optional(Schema.bool()),
            "description", Schema.optional(Schema.string()).annotate("description",
                    "Description of when to use the agent"),
            "mode", Schema.optional(Schema.literals("subagent", "primary", "all")),
            "hidden", Schema.optional(Schema.bool()).annotate("description",
                    "Hide this subagent from the @ autocomplete menu (default: false, only applies to mode: subagent)"),
            "options", Schema.optional(Schema.record(Schema.string(), Schema.any())),
            "color", Schema.optional(Color).annotate("description",
                    "Hex color code (e.g., #FF5733) or theme color (e.g., primary)"),
            "steps", Schema.optional(opencode.schema.Schema.PositiveInt).annotate("description",
                    "Maximum number of agentic iterations before forcing text-only response"),
            "maxSteps", Schema.optional(opencode.schema.Schema.PositiveInt).annotate("description",
                    "@deprecated Use 'steps' field instead."),
            "permission", Schema.optional(Permission.Info));

    private static final Schema<Rec> AgentSchema = Schema.structWithRest(Schema.struct(FIELDS),
            List.of(Schema.record(Schema.string(), Schema.any())));

    /** Upstream {@code KNOWN_KEYS}: {@code name} plus every schema field. */
    static final Set<String> KNOWN_KEYS = known();

    private static Set<String> known() {
        java.util.HashSet<String> s = new java.util.HashSet<>(FIELDS.keySet());
        s.add("name");
        return Set.copyOf(s);
    }

    /** Upstream {@code normalize}: folds unknown keys into {@code options}, merges legacy tools and permission. */
    static Rec normalize(Rec agent) {
        Map<String, Object> options = new LinkedHashMap<>();
        if (agent.get("options") instanceof Map<?, ?> o) for (Map.Entry<?, ?> e : o.entrySet()) options.put(String.valueOf(e.getKey()), e.getValue());
        for (Map.Entry<String, Object> e : agent.entrySet()) {
            if (!KNOWN_KEYS.contains(e.getKey())) options.put(e.getKey(), e.getValue());
        }

        // A map keeps each key's first position when a later entry overrides it, like Object.assign.
        Map<String, Object> permission = new LinkedHashMap<>();
        for (Object item : listOf(agent.get("tools"))) {
            List<?> pair = (List<?>) item;
            String tool = (String) pair.get(0);
            String action = Boolean.TRUE.equals(pair.get(1)) ? "allow" : "deny";
            permission.put(tool.equals("write") || tool.equals("patch") ? "edit" : tool, action);
        }
        for (Object item : listOf(agent.get("permission"))) {
            List<?> pair = (List<?>) item;
            permission.put((String) pair.get(0), pair.get(1));
        }

        Object steps = agent.get("steps") != null ? agent.get("steps") : agent.get("maxSteps");
        Map<String, Object> out = new LinkedHashMap<>(agent);
        out.put("options", options);
        List<List<Object>> perms = new ArrayList<>();
        for (Map.Entry<String, Object> e : permission.entrySet()) perms.add(List.of(e.getKey(), e.getValue()));
        out.put("permission", perms);
        if (steps != null) out.put("steps", steps);
        return new Rec(out);
    }

    private static List<?> listOf(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    /** Upstream {@code Info} (identifier {@code AgentConfig}). Decodes through {@link #normalize}. */
    public static final Schema<Rec> Info = AgentSchema.transform(
            Schema.toType(AgentSchema), (Rec r) -> normalize(r), (Rec r) -> r)
            .annotate("identifier", "AgentConfig");
}
