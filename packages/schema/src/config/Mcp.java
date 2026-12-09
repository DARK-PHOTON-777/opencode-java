package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.Map;

/**
 * Upstream {@code export * as ConfigMCP from "./mcp.js"}. Aliases of the {@code opencode.schema.Mcp} constants
 * (ported in the same milestone by the mcp.ts batch).
 */
public final class Mcp {
    private Mcp() {}

    public static final Schema<Rec> Timeout = opencode.schema.Mcp.TimeoutConfig;
    public static final Schema<Rec> Local = opencode.schema.Mcp.LocalConfig;
    public static final Schema<Rec> OAuth = opencode.schema.Mcp.OAuthConfig;
    public static final Schema<Rec> Remote = opencode.schema.Mcp.RemoteConfig;
    public static final Schema<Object> Server = opencode.schema.Mcp.ServerConfig;
    public static final Schema<Object> Protocol = opencode.schema.Mcp.Protocol;

    /** {@code Info}: both fields may be null; servers is {@code Record<string, Server>}. */
    public record Info(Rec timeout, Map<String, Object> servers) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.MCP", Schema.fields(
        "timeout", optional(Timeout),
        "servers", optional(Schema.record(Schema.string(), Server))));
}
