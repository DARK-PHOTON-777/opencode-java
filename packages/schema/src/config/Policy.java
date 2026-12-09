package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.Map;

/** Upstream {@code export * as ConfigPolicy from "./policy.js"}. */
public final class Policy {
    private Policy() {}

    public static final Schema<Object> Effect = Schema.literals("allow", "deny");

    /**
     * - provider.use: resource is a provider ID. tool.use: {@code <tool>:<input>}. experimental.tool.auto,
     * experimental.permission.save: as tool.use. experimental.server.pair: resource {@code *}.
     * integration.connect / integration.use: integration ID, or {@code <integration>#<account>}.
     * mcp.use, skill.use, plugin.use, websearch.use: server name, skill ID, plugin target, provider ID.
     */
    public static final Schema<Object> Action = Schema.literals(
        "provider.use", "tool.use", "experimental.tool.auto", "experimental.permission.save",
        "experimental.server.pair", "integration.connect", "integration.use", "mcp.use", "skill.use",
        "plugin.use", "websearch.use");

    private static final Schema<Rec> Statement = Schema.struct(
        "action", Action,
        "resource", Schema.string(),
        "effect", Effect);

    // Before mcp.use, skill.use and plugin.use existed, integration.use covered them with a resource prefix.
    private static final Map<String, String> legacy = Map.of(
        "mcp", "mcp.use",
        "skill", "skill.use",
        "plugin", "plugin.use");

    static Rec upgrade(Rec policy) {
        if (!"integration.use".equals(policy.get("action"))) return policy;
        String resource = policy.str("resource");
        int separator = resource.indexOf(':');
        String action = separator == -1 ? null : legacy.get(resource.substring(0, separator));
        if (action == null) return policy;
        return policy.with("action", action).with("resource", resource.substring(separator + 1));
    }

    public static final Schema<Rec> Info = Statement.pipe(
        Schema.<Rec, Rec, Rec>decodeTo(Schema.toType(Statement), Policy::upgrade, r -> r));
}
