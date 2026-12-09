package opencode.core.plugin.provider;

import java.util.List;

/**
 * Port of plugin/provider/prompt-cache-key.ts (PromptCacheKeyPlugin). stub:@opencode/plugin (host Context not ported).
 * Chat-completions `prompt_cache_key` body support for catalog providers without a dedicated AI package.
 */
public final class PromptCacheKey {
    private PromptCacheKey() {}

    public static final String ID = "opencode.provider.prompt-cache-key";

    // Audited per provider (docs + OpenAPI + SDK request types); only unscoped body-key support is listed.
    // Scoped-only support is left off because the boolean cannot express route scope:
    // fastrouter (GPT-5.6 routes only), frogbot (Google/Vertex routes only).
    public static final List<String> providerIDs = List.of(
            "abliteration-ai",
            "aihubmix",
            "anyapi",
            "auriko",
            "edenai",
            "jalapeno",
            "llama",
            "morph",
            "snowflake-cortex",
            "tencent-tokenhub",
            "upstage",
            "venice");

    public static Object effect(Object ctx) {
        throw new UnsupportedOperationException("needs: packages/plugin/src/effect/plugin.ts");
    }
}
