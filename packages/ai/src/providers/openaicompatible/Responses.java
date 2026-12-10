package opencode.ai.providers.openaicompatible;

import java.util.Map;
import opencode.ai.Provider;
import opencode.ai.ProviderPackage;
import opencode.ai.providers.OpenAICompatibleResponses;

/**
 * Upstream {@code ai/src/providers/openai-compatible/responses.ts}: {@code export * from "../openai-compatible-responses.js"}.
 *
 * <p>Java has no re-export, so the names are delegated: {@link #openaiCompatibleResponses} and {@link #model} are the
 * {@code opencode.ai.providers.OpenAICompatibleResponses} members. Package path
 * {@code @opencode/ai/providers/openai-compatible/responses} maps to this class.
 */
public final class Responses {
    private Responses() {}

    /** Re-export of {@link OpenAICompatibleResponses#openaiCompatibleResponses}. */
    public static Provider.Instance openaiCompatibleResponses(Map<String, Object> settings) {
        return OpenAICompatibleResponses.openaiCompatibleResponses(settings);
    }

    /** Re-export of {@link OpenAICompatibleResponses#model}. */
    public static final ProviderPackage.Model model = OpenAICompatibleResponses.model;
}
