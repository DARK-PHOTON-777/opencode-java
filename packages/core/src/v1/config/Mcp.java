package opencode.core.v1.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Port of v1/config/mcp.ts (namespace {@code ConfigMCPV1}). */
public final class Mcp {
    private Mcp() {}

    /** Upstream {@code Local} (identifier {@code McpLocalConfig}). */
    public static final Schema<Rec> Local = Schema.struct(
            "type", Schema.literal("local").annotate("description", "Type of MCP server connection"),
            "command", Schema.mutable(Schema.array(Schema.string())).annotate("description",
                    "Command and arguments to run the MCP server"),
            "cwd", Schema.optional(Schema.string()).annotate("description",
                    "Working directory for the MCP server process. Relative paths resolve from the workspace directory."),
            "environment", Schema.optional(Schema.record(Schema.string(), Schema.string())).annotate("description",
                    "Environment variables to set when running the MCP server"),
            "enabled", Schema.optional(Schema.bool()).annotate("description",
                    "Enable or disable the MCP server on startup"),
            "codemode", Schema.optional(Schema.bool()).annotate("description",
                    "Expose this server's tools through Code Mode. Defaults to true."),
            "timeout", Schema.optional(opencode.schema.Schema.PositiveInt).annotate("description",
                    "Timeout in ms for MCP server requests. Defaults to 5000 (5 seconds) if not specified."))
            .annotate("identifier", "McpLocalConfig");

    /** Upstream {@code OAuth} (identifier {@code McpOAuthConfig}). */
    public static final Schema<Rec> OAuth = Schema.struct(
            "clientId", Schema.optional(Schema.string()).annotate("description",
                    "OAuth client ID. If not provided, dynamic client registration (RFC 7591) will be attempted."),
            "clientSecret", Schema.optional(Schema.string()).annotate("description",
                    "OAuth client secret (if required by the authorization server)"),
            "scope", Schema.optional(Schema.string()).annotate("description",
                    "OAuth scopes to request during authorization"),
            "callbackPort", Schema.optional(Schema.integer().check(Schema.isBetween(1, 65535))).annotate("description",
                    "Port for the local OAuth callback server (default: 19876). Shorthand for redirectUri when only the port needs changing. Ignored if redirectUri is set."),
            "redirectUri", Schema.optional(Schema.string()).annotate("description",
                    "OAuth redirect URI (default: http://127.0.0.1:19876/mcp/oauth/callback)."))
            .annotate("identifier", "McpOAuthConfig");

    /** Upstream {@code Remote} (identifier {@code McpRemoteConfig}). */
    public static final Schema<Rec> Remote = Schema.struct(
            "type", Schema.literal("remote").annotate("description", "Type of MCP server connection"),
            "url", Schema.string().annotate("description", "URL of the remote MCP server"),
            "enabled", Schema.optional(Schema.bool()).annotate("description",
                    "Enable or disable the MCP server on startup"),
            "codemode", Schema.optional(Schema.bool()).annotate("description",
                    "Expose this server's tools through Code Mode. Defaults to true."),
            "headers", Schema.optional(Schema.record(Schema.string(), Schema.string())).annotate("description",
                    "Headers to send with the request"),
            "oauth", Schema.optional(Schema.union(OAuth, Schema.literal(false))).annotate("description",
                    "OAuth authentication configuration for the MCP server. Set to false to disable OAuth auto-detection."),
            "timeout", Schema.optional(opencode.schema.Schema.PositiveInt).annotate("description",
                    "Timeout in ms for MCP server requests. Defaults to 5000 (5 seconds) if not specified."))
            .annotate("identifier", "McpRemoteConfig");

    /** Upstream {@code Info}: discriminated union on {@code type}. */
    public static final Schema<Object> Info = Schema.<Object>union(Local, Remote).annotate("discriminator", "type");
}
