package opencode.ai.providers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import opencode.ai.schema.Options;

/**
 * Upstream {@code ai/src/providers/openai-options.ts} ({@code export * as OpenAIOptions}).
 *
 * <p>The TS {@code OpenAIOptionsInput} object type (every key optional, plus the index signature) is a
 * {@code Map<String, Object>} here: keys {@code store}, {@code metadata}, {@code safetyIdentifier}, {@code streamOptions},
 * {@code topLogprobs}, {@code reasoningEffort}, {@code reasoningSummary}, {@code include}, {@code textVerbosity},
 * {@code serviceTier} (a string, the Responses tiers plus {@code scale}, {@code fast}, {@code ultrafast}),
 * {@code truncation}, {@code allowedTools}, {@code maxToolCalls}, {@code parallelToolCalls}, and the advanced
 * {@code contextManagement}, {@code reasoningMode}, {@code reasoningContext}. The three advanced types are the sibling
 * {@code OpenAIResponses} records (not ported yet); they are read only as opaque values here.
 *
 * <p>Only the six keys of {@code openAINativeOptions} reach the native options; the rest pass through the caller.
 */
public final class OpenAIOptions {
    private OpenAIOptions() {}

    /** The keys {@code openAINativeOptions} copies, in upstream order. */
    private static final List<String> NATIVE_KEYS =
            List.of("store", "reasoningEffort", "reasoningSummary", "include", "textVerbosity", "serviceTier");

    // Drops absent entries, as upstream's `definedEntries` filter does.
    private static Map<String, Object> definedEntries(Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        input.forEach((key, value) -> {
            if (value != null) out.put(key, value);
        });
        return out;
    }

    // Upstream's `openAINativeOptions` (not exported): null when no key is set.
    private static Map<String, Object> openAINativeOptions(Map<String, Object> options) {
        Map<String, Object> picked = new LinkedHashMap<>();
        for (String key : NATIVE_KEYS) picked.put(key, options == null ? null : options.get(key));
        Map<String, Object> result = definedEntries(picked);
        return result.isEmpty() ? null : result;
    }

    /**
     * Upstream {@code gpt5DefaultOptions}: GPT-5 reasoning models (not chat or pro) default to medium effort, an automatic
     * summary and the encrypted reasoning carried forward. Null for any other model.
     */
    public static Map<String, Object> gpt5DefaultOptions(String modelID) {
        String id = modelID.toLowerCase(Locale.ROOT);
        if (!id.contains("gpt-5") || id.contains("gpt-5-chat") || id.contains("gpt-5-pro")) return null;
        // GPT-5 reasoning models are configured stateless (`store: false`) by `openAIDefaultOptions` below, so the only way
        // a follow-up turn can carry reasoning state is via the encrypted reasoning include. Without this, callers using
        // the default model facade get reasoning summaries they cannot replay statelessly.
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("reasoningEffort", "medium");
        defaults.put("reasoningSummary", "auto");
        defaults.put("include", List.of("reasoning.encrypted_content"));
        return openAINativeOptions(defaults);
    }

    /** Upstream {@code openAIDefaultOptions}: stateless storage, plus the GPT-5 defaults for the model ID. */
    public static Map<String, Object> openAIDefaultOptions(String modelID) {
        Map<String, Object> stateless = new LinkedHashMap<>();
        stateless.put("store", false);
        return Options.mergeNativeOptions(openAINativeOptions(stateless), gpt5DefaultOptions(modelID));
    }
}
