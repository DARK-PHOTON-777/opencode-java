package opencode.ai.schema;

import effect4j.Schema;

/** Upstream {@code ai/src/schema/ids.ts}. Each exported value/type pair becomes a Schema constant (type = String). */
public final class Ids {
    private Ids() {}

    /** Stable string identifier for a protocol implementation. */
    public static final Schema<String> ProtocolID = Schema.string();
    /** Stable string identifier for the runnable route. */
    public static final Schema<String> RouteID = Schema.string();
    public static final Schema<String> ModelID = Schema.string().branded("AI.ModelID");
    public static final Schema<String> ProviderID = Schema.string().branded("AI.ProviderID");
    public static final Schema<String> ResponseID = Schema.string();
    public static final Schema<String> ContentBlockID = Schema.string();
    public static final Schema<String> ToolCallID = Schema.string();
}
