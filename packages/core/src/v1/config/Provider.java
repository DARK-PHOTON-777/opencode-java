package opencode.core.v1.config;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Port of v1/config/provider.ts (namespace {@code ConfigProviderV1}). */
public final class Provider {
    private Provider() {}

    public static final Schema<Object> ModelStatus = Schema.literals("alpha", "beta", "deprecated", "active");

    private static final Schema<Object> Modality = Schema.literals("text", "audio", "image", "video", "pdf");

    private static final Schema<Rec> CostTier = Schema.struct(
            "input", Schema.finite(),
            "output", Schema.finite(),
            "cache_read", Schema.optional(Schema.finite()),
            "cache_write", Schema.optional(Schema.finite()));

    /** Upstream {@code Model}. Variant bodies are {@code StructWithRest} records. */
    public static final Schema<Rec> Model = Schema.struct(
            "id", Schema.optional(Schema.string()),
            "name", Schema.optional(Schema.string()),
            "family", Schema.optional(Schema.string()),
            "release_date", Schema.optional(Schema.string()),
            "attachment", Schema.optional(Schema.bool()),
            "reasoning", Schema.optional(Schema.bool()),
            "temperature", Schema.optional(Schema.bool()),
            "tool_call", Schema.optional(Schema.bool()),
            "interleaved", Schema.optional(Schema.union(
                    Schema.bool(), Schema.string(), Schema.struct("field", Schema.string()))),
            "cost", Schema.optional(Schema.struct(
                    "input", Schema.finite(),
                    "output", Schema.finite(),
                    "cache_read", Schema.optional(Schema.finite()),
                    "cache_write", Schema.optional(Schema.finite()),
                    "context_over_200k", Schema.optional(CostTier))),
            "limit", Schema.optional(Schema.struct(
                    "context", Schema.optional(Schema.finite()),
                    "input", Schema.optional(Schema.finite()),
                    "output", Schema.optional(Schema.finite()))),
            "modalities", Schema.optional(Schema.struct(
                    "input", Schema.optional(Schema.mutable(Schema.array(Modality))),
                    "output", Schema.optional(Schema.mutable(Schema.array(Modality))))),
            "experimental", Schema.optional(Schema.bool()),
            "status", Schema.optional(ModelStatus),
            "provider", Schema.optional(Schema.struct(
                    "npm", Schema.optional(Schema.string()),
                    "api", Schema.optional(Schema.string()))),
            "options", Schema.optional(Schema.record(Schema.string(), Schema.any())),
            "headers", Schema.optional(Schema.record(Schema.string(), Schema.string())),
            "variants", Schema.optional(Schema.record(Schema.string(), Schema.structWithRest(
                    Schema.struct("disabled", Schema.optional(Schema.bool()).annotate("description",
                            "Disable this variant for the model")),
                    List.of(Schema.record(Schema.string(), Schema.any()))))).annotate("description",
                    "Variant-specific configuration"));

    /** Upstream {@code Info} (identifier {@code ProviderConfig}). */
    public static final Schema<Rec> Info = Schema.struct(
            "api", Schema.optional(Schema.string()),
            "name", Schema.optional(Schema.string()),
            "env", Schema.optional(Schema.mutable(Schema.array(Schema.string()))),
            "id", Schema.optional(Schema.string()),
            "npm", Schema.optional(Schema.string()),
            "whitelist", Schema.optional(Schema.mutable(Schema.array(Schema.string()))),
            "blacklist", Schema.optional(Schema.mutable(Schema.array(Schema.string()))),
            "options", Schema.optional(Schema.structWithRest(
                    Schema.struct(
                            "apiKey", Schema.optional(Schema.string()),
                            "baseURL", Schema.optional(Schema.string()),
                            "enterpriseUrl", Schema.optional(Schema.string()).annotate("description",
                                    "GitHub Enterprise URL for copilot authentication"),
                            "setCacheKey", Schema.optional(Schema.bool()).annotate("description",
                                    "Enable promptCacheKey for this provider (default false)"),
                            "timeout", Schema.optional(Schema.union(
                                    opencode.schema.Schema.PositiveInt, Schema.literal(false))).annotate("description",
                                    "Timeout in milliseconds for full requests to this provider. Set to false to disable timeout."),
                            "headerTimeout", Schema.optional(Schema.union(
                                    opencode.schema.Schema.PositiveInt, Schema.literal(false))).annotate("description",
                                    "Timeout in milliseconds to wait for response headers. Provider integrations may set defaults. Set to false to disable timeout."),
                            "chunkTimeout", Schema.optional(opencode.schema.Schema.PositiveInt).annotate("description",
                                    "Timeout in milliseconds between streamed SSE chunks for this provider. If no chunk arrives within this window, the request is aborted.")),
                    List.of(Schema.record(Schema.string(), Schema.any())))),
            "models", Schema.optional(Schema.record(Schema.string(), Model)))
            .annotate("identifier", "ProviderConfig");
}
