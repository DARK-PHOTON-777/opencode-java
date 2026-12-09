package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Provider from "./provider.js"}.
 * Statics: {@code ID.opencode ...} -> {@code ID_opencode ...}; {@code Info.empty(id)} -> {@link #Info_empty}.
 * {@code Event = { Updated, Definitions }} -> {@link #Event_Updated} / {@link #Event_Definitions}.
 * Known gap: {@code Schema.TemplateLiteral} is not in the shim; {@link #CacheTTL} is a string with the same pattern check.
 */
public final class Provider {
    private Provider() {}

    public static final Schema<String> ID = Schema.string().branded("Provider.ID").annotate("identifier", "Provider.ID");

    public static final String ID_opencode = "opencode";
    public static final String ID_anthropic = "anthropic";
    public static final String ID_openai = "openai";
    public static final String ID_google = "google";
    public static final String ID_googleVertex = "google-vertex";
    public static final String ID_githubCopilot = "github-copilot";
    public static final String ID_claudeAgent = "claude-agent";
    public static final String ID_amazonBedrock = "amazon-bedrock";
    public static final String ID_azure = "azure";
    public static final String ID_openrouter = "openrouter";
    public static final String ID_mistral = "mistral";
    public static final String ID_gitlab = "gitlab";

    private static final Event.Definition Updated = Event.ephemeral("provider.updated", Map.of());
    public static final Event.Definition Event_Updated = Updated;
    public static final List<Event.Definition> Event_Definitions = Event.inventory(Updated);

    public static final Schema<String> Package = Schema.string();

    public static final Schema<Object> Activation = Schema.literals("auto", "enabled", "disabled");

    public static final Schema<Object> Compaction = Schema.<Object>union(
            Schema.struct("type", Schema.literal("summary")),
            Schema.struct("type", Schema.literal("native")))
        .pipe(Schema.<Object>toTaggedUnion("type"))
        .annotate("identifier", "Provider.Compaction");

    /** "websocket" on a route without a WebSocket channel warns and falls back to HTTP. */
    public static final Schema<Object> Transport =
        Schema.literals("http", "websocket").annotate("identifier", "Provider.Transport");

    /** Prompt-cache lifetime such as "5m", "30m", "1h" or "24h", in models.dev's duration format. */
    public static final Schema<String> CacheTTL = Schema.string()
        .check(Schema.isPattern("^\\d+(ms|s|m|h|d)$"))
        .annotate("identifier", "Provider.CacheTTL");

    /** Keep-alive requests for this provider's or model's sessions; overrides the top-level {@code warming}. */
    public static final Schema<Object> CacheWarming = Schema.<Object>union(
            Schema.bool(),
            Schema.struct(
                // Settings hold JSON, so durations stay strings here; the warming plugin parses them.
                "interval", opencode.schema.Schema.optional(Schema.<Object>union(Schema.literal("auto"), Schema.string()))
                    .annotate("description", "Duration such as \"4 minutes\", or \"auto\" (default) for 90% of the model's cache.ttl"),
                "duration", opencode.schema.Schema.optional(Schema.string())
                    .annotate("description", "Duration such as \"30 minutes\"")))
        .annotate("identifier", "Provider.CacheWarming");

    /** Prompt-cache settings. {@code ttl} is sent to the provider as given; each provider accepts its own set. */
    public static final Schema<Rec> Cache = Schema.struct(
            "ttl", opencode.schema.Schema.optional(CacheTTL),
            "warming", opencode.schema.Schema.optional(CacheWarming))
        .annotate("identifier", "Provider.Cache");

    /** HTTP request body compression; only endpoints known to decode it should enable it. */
    public static final Schema<Object> Encoding =
        Schema.literals("zstd", "gzip", "none").annotate("identifier", "Provider.Encoding");

    private static final Schema<Object> Timeout =
        opencode.schema.Schema.optional(Schema.<Object>union(Schema.finite(), Schema.literal(false)));

    /** Client certificate for gateways that require mutual TLS. Values are PEM text; use {@code {file:...}} to read a file. */
    public static final Schema<Rec> Tls = Schema.struct(
            "cert", Schema.string().annotate("description", "PEM client certificate, usually `{file:/path/to/client.pem}`"),
            "key", Schema.string().annotate("description", "PEM private key, usually `{file:/path/to/client.key}`"),
            "passphrase", opencode.schema.Schema.optional(Schema.string())
                .annotate("description", "Passphrase for an encrypted private key"))
        .annotate("identifier", "Provider.Tls");

    /** Upstream {@code Settings.schema} (the named-fields struct inside the StructWithRest). */
    public static final Schema<Rec> Settings_schema = Schema.struct(
        "timeout", Timeout,
        "headerTimeout", Timeout,
        "chunkTimeout", Timeout,
        "compaction", opencode.schema.Schema.optional(Compaction),
        "cache", opencode.schema.Schema.optional(Cache),
        "transport", opencode.schema.Schema.optional(Transport),
        "encoding", opencode.schema.Schema.optional(Encoding),
        "tls", opencode.schema.Schema.optional(Tls));

    /** Upstream {@code Settings.records}. */
    public static final List<Schema<?>> Settings_records = List.of(Schema.record(Schema.string(), Schema.any()));

    // The named fields are the settings OpenCode reads itself; every other key is a provider option for the provider package.
    public static final Schema<Rec> Settings = Schema.structWithRest(Settings_schema, Settings_records)
        .annotate("identifier", "Provider.Settings");

    public static final Map<String, Schema<?>> Overlays = Schema.fields(
        "settings", opencode.schema.Schema.optional(Settings),
        "headers", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.string())),
        "body", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.any())));

    public static final Schema<Rec> Request = Schema.struct(
            "settings", Settings.withConstructorDefault(() -> Rec.EMPTY),
            "headers", Schema.record(Schema.string(), Schema.string()),
            "body", Schema.record(Schema.string(), Schema.any()))
        .annotate("identifier", "Provider.Request");

    public static final Schema<Rec> Info = Schema.struct(Schema.fieldsOf(
            Schema.fields(
                "id", ID,
                "canonical", opencode.schema.Schema.optional(ID),
                "integrationID", opencode.schema.Schema.optional(Integration.ID),
                "name", Schema.string(),
                "activation", Activation,
                "package", Package,
                /** Inherited by every model of this provider; model compatibility overrides individual fields. */
                "compatibility", opencode.schema.Schema.optional(ModelCompatibility.ProviderCompatibility)),
            flat(Overlays)))
        .annotate("identifier", "Provider.Info");

    /** Upstream statics {@code Info.empty}. */
    public static Rec Info_empty(String id) {
        return Rec.of("id", id, "name", id, "activation", "auto", "package", "");
    }

    private static Object[] flat(Map<String, Schema<?>> fields) {
        Object[] kv = new Object[fields.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : fields.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }
}
