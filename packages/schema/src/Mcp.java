package opencode.schema;

import static opencode.schema.Schema.PositiveInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Mcp from "./mcp.js"}. */
public final class Mcp {
    private Mcp() {}

    public record TimeoutConfig(Number startup, Number catalog, Number execution) implements Schema.Codec {}

    public static final Schema<Rec> TimeoutConfig = Schema.clazz("Mcp.TimeoutConfig", Schema.fields(
        "startup", optional(PositiveInt).annotate("description",
            "Maximum time in milliseconds to establish and initialize the MCP server."),
        "catalog", optional(PositiveInt).annotate("description",
            "Maximum time in milliseconds to wait for MCP discovery requests such as tools/list and prompts/list."),
        "execution", optional(PositiveInt).annotate("description",
            "Maximum time in milliseconds to wait for MCP tool and prompt execution.")));

    public static final Schema<Object> Protocol = Schema.literals("legacy", "auto", "2026-07-28").annotate(Map.of(
        "identifier", "Mcp.Protocol",
        "description",
        "MCP protocol negotiation. \"auto\" (default) probes for the 2026-07-28 revision and falls back to legacy when the server does not support it. \"legacy\" opens with the initialize handshake and speaks protocol revisions up to 2025-11-25. \"2026-07-28\" requires that revision and fails otherwise."));

    public record LocalConfig(String type, List<String> command, String cwd, Map<String, String> environment,
                              Boolean disabled, Boolean codemode, Rec timeout, String protocol, Boolean pool)
        implements Schema.Codec {}

    public static final Schema<Rec> LocalConfig = Schema.clazz("Mcp.LocalConfig", Schema.fields(
        "type", Schema.literal("local"),
        "command", Schema.array(Schema.string()),
        "cwd", optional(Schema.string()).annotate("description",
            "Working directory for the MCP server process. Relative paths resolve from the workspace directory."),
        "environment", optional(Schema.record(Schema.string(), Schema.string())),
        "disabled", optional(Schema.bool()),
        "codemode", optional(Schema.bool()).annotate("description",
            "Expose this server's tools through Code Mode. Defaults to true."),
        "timeout", optional(TimeoutConfig),
        "protocol", optional(Protocol),
        "pool", optional(Schema.bool()).annotate("description",
            "Share one connection to this server across every directory that configures it identically, instead of one per directory. Only connections that negotiate the 2026-07-28 revision are shared; an unset \"protocol\" becomes \"auto\", and \"legacy\" never shares. Defaults to false.")));

    public record OAuthConfig(String client_id, String client_secret, String scope, Number callback_port,
                              String redirect_uri, String auth_server_metadata_url) implements Schema.Codec {}

    public static final Schema<Rec> OAuthConfig = Schema.clazz("Mcp.OAuthConfig", Schema.fields(
        "client_id", optional(Schema.string()),
        "client_secret", optional(Schema.string()),
        "scope", optional(Schema.string()),
        "callback_port", optional(Schema.integer().check(Schema.isBetween(1, 65535))),
        "redirect_uri", optional(Schema.string()),
        "auth_server_metadata_url", optional(Schema.string()).annotate("description",
            "URL of the OAuth or OpenID Connect authorization server metadata document. Set when the MCP server does not publish protected resource metadata that names its authorization server.")));

    public record RemoteConfig(String type, String url, Map<String, String> headers, Object oauth, Boolean disabled,
                               Boolean codemode, Rec timeout, String protocol, Boolean pool)
        implements Schema.Codec {}

    public static final Schema<Rec> RemoteConfig = Schema.clazz("Mcp.RemoteConfig", Schema.fields(
        "type", Schema.literal("remote"),
        "url", Schema.string(),
        "headers", optional(Schema.record(Schema.string(), Schema.string())),
        "oauth", optional(Schema.<Object>union(OAuthConfig, Schema.literal(false))),
        "disabled", optional(Schema.bool()),
        "codemode", optional(Schema.bool()).annotate("description",
            "Expose this server's tools through Code Mode. Defaults to true."),
        "timeout", optional(TimeoutConfig),
        "protocol", optional(Protocol),
        "pool", optional(Schema.bool()).annotate("description",
            "Share one connection to this server across every directory that configures it identically, instead of one per directory. Only connections that negotiate the 2026-07-28 revision are shared; an unset \"protocol\" becomes \"auto\", and \"legacy\" never shares. Defaults to true.")));

    public static final Schema<Object> ServerConfig =
        Schema.<Object>union(LocalConfig, RemoteConfig).asTaggedUnion("type");

    private static final Schema<Rec> Connected = Schema.struct("status", Schema.literal("connected"))
        .annotate("identifier", "Mcp.Status.Connected");
    private static final Schema<Rec> Pending = Schema.struct("status", Schema.literal("pending"))
        .annotate("identifier", "Mcp.Status.Pending");
    private static final Schema<Rec> Disabled = Schema.struct("status", Schema.literal("disabled"))
        .annotate("identifier", "Mcp.Status.Disabled");
    private static final Schema<Rec> Failed = Schema.struct("status", Schema.literal("failed"), "error", Schema.string())
        .annotate("identifier", "Mcp.Status.Failed");
    private static final Schema<Rec> NeedsAuth =
        Schema.struct("status", Schema.literal("needs_auth"), "error", Schema.string())
            .annotate("identifier", "Mcp.Status.NeedsAuth");

    public static final Schema<Object> Status =
        Schema.<Object>union(Connected, Pending, Disabled, Failed, NeedsAuth).asTaggedUnion("status");

    /**
     * An MCP Events subscription: {@code pending} until its server confirms the stream, {@code active} while it does,
     * and {@code ended} when the server terminated or rejected it, or no longer offers events. Pending covers a server
     * that is not connected. Experimental: MCP Events is a draft extension; may change without compatibility
     * guarantees.
     */
    public static final Schema<Object> SubscriptionStatus = Schema.<Object>union(
        Schema.struct("status", Schema.literal("pending")),
        Schema.struct("status", Schema.literal("active")),
        Schema.struct("status", Schema.literal("ended"), "reason", Schema.literal("unavailable")),
        Schema.struct(
            "status", Schema.literal("ended"),
            "reason", Schema.literals("terminated", "rejected"),
            "error", Schema.struct("code", Schema.number(), "message", Schema.string())))
        .annotate("identifier", "Mcp.SubscriptionStatus");

    public record Server(String name, Object status, String title, String integrationID) implements Schema.Codec {}

    public static final Schema<Rec> Server = Schema.struct(
        "name", Schema.string(),
        "status", Status,
        // Display title from the connected server's `serverInfo.title`; absent while disconnected or when not provided.
        "title", optional(Schema.string()),
        // Set for remote servers registered as OAuth integrations; lets clients act on the right integration
        // without matching by name, which could collide with provider or plugin integrations.
        "integrationID", optional(IntegrationId.IntegrationID)).annotate("identifier", "Mcp.Server");

    public record Resource(String server, String name, String uri, String description, String mimeType)
        implements Schema.Codec {}

    public static final Schema<Rec> Resource = Schema.struct(
        "server", Schema.string(),
        "name", Schema.string(),
        "uri", Schema.string(),
        "description", optional(Schema.string()),
        "mimeType", optional(Schema.string())).annotate("identifier", "Mcp.Resource");

    public record ResourceTemplate(String server, String name, String uriTemplate, String description, String mimeType)
        implements Schema.Codec {}

    public static final Schema<Rec> ResourceTemplate = Schema.struct(
        "server", Schema.string(),
        "name", Schema.string(),
        "uriTemplate", Schema.string(),
        "description", optional(Schema.string()),
        "mimeType", optional(Schema.string())).annotate("identifier", "Mcp.ResourceTemplate");

    public record ResourceCatalog(List<Rec> resources, List<Rec> templates) implements Schema.Codec {}

    public static final Schema<Rec> ResourceCatalog = Schema.struct(
        "resources", Schema.array(Resource),
        "templates", Schema.array(ResourceTemplate)).annotate("identifier", "Mcp.ResourceCatalog");

    private static final Schema<Rec> Meta = Schema.record(Schema.string(), Schema.json());

    public static final Schema<Object> ResourceContentPart = Schema.<Object>union(
        Schema.struct(
            "type", Schema.literal("text"),
            "uri", Schema.string(),
            "text", Schema.string(),
            "mimeType", optional(Schema.string()),
            "_meta", optional(Meta)),
        Schema.struct(
            "type", Schema.literal("blob"),
            "uri", Schema.string(),
            "blob", Schema.string(),
            "mimeType", optional(Schema.string()),
            "_meta", optional(Meta)))
        .asTaggedUnion("type")
        .annotate("identifier", "Mcp.ResourceContentPart");

    public record ResourceContent(String server, String uri, List<Object> contents) implements Schema.Codec {}

    public static final Schema<Rec> ResourceContent = Schema.struct(
        "server", Schema.string(),
        "uri", Schema.string(),
        "contents", Schema.array(ResourceContentPart)).annotate("identifier", "Mcp.ResourceContent");

    /** The MCP Apps extension, which servers check before attaching views to their tools. */
    public static final String APP_EXTENSION = "io.modelcontextprotocol/ui";
    /** The type of an MCP App's view, an HTML document. */
    public static final String APP_MIME = "text/html;profile=mcp-app";

    /** A tool result as an MCP App's view receives it, with the server's own content blocks. */
    public record AppCallResult(Boolean isError, List<Rec> content, Object structuredContent, Rec _meta)
        implements Schema.Codec {}

    public static final Schema<Rec> AppCallResult = Schema.struct(
        "isError", Schema.bool(),
        "content", Schema.array(Meta),
        "structuredContent", optional(Schema.json()),
        "_meta", optional(Meta)).annotate("identifier", "Mcp.AppCallResult");
}
