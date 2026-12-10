package opencode.ai.providers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.Api;
import opencode.ai.Decision;
import opencode.ai.Provider;
import opencode.ai.ProviderPackage;
import opencode.ai.protocols.OpenAICompatibleChat;
import opencode.ai.protocols.OpenAIEmbeddings;
import opencode.ai.protocols.OpenAIImages;
import opencode.ai.protocols.OpenAISpeech;
import opencode.ai.protocols.OpenAITranscription;
import opencode.ai.protocols.SystemOne;

/**
 * Upstream {@code ai/src/providers/openai-compatible.ts} ({@code export * as OpenAICompatible}).
 *
 * <p>A host that serves the OpenAI API at {@code baseURL}. The base URL is required (a missing one is a
 * {@link opencode.ai.schema.Errors.ProviderConfigurationError} when the model is made), and the API key is optional: an
 * {@code OPENAI_COMPATIBLE} key is read from the environment only when set, and {@code apiKey: false} sends none.
 *
 * <p>Sibling dependencies: {@code OpenAIImages}, {@code OpenAIEmbeddings}, {@code OpenAISpeech},
 * {@code OpenAITranscription} and {@code SystemOne} (protocols batch, parallel). Until they land this file does not compile.
 */
public final class OpenAICompatible {
    private OpenAICompatible() {}

    /**
     * Upstream {@code openaiCompatible({ provider, ...settings })}: the provider for a host at {@code settings.baseURL}.
     * {@code provider} names the provider models report and {@code native} is keyed by (default {@code openai-compatible}).
     */
    public static Provider.Instance openaiCompatible(Map<String, Object> settings) {
        Map<String, Object> rest = new LinkedHashMap<>(settings == null ? Map.of() : settings);
        Object provider = rest.remove("provider");

        Map<String, Object> apis = new LinkedHashMap<>();
        // `with({})` is the identity patch, so the API is used as built.
        apis.put("language", OpenAICompatibleChat.api);
        apis.put("image", OpenAIImages.api);
        apis.put("embedding", OpenAIEmbeddings.api);
        apis.put("speech", OpenAISpeech.api);
        apis.put("transcription", OpenAITranscription.api);
        // Compatible hosts follow llama.cpp's System One API, which takes inline media in root `images` (alias of `files`).
        apis.put("decision", SystemOne.api.with(new Api.DecisionPatch(
                null, null, null, null, null, new Decision.DecisionModelCompatibility("root"))));

        Provider.Input input = new Provider.Input(
                provider == null ? "openai-compatible" : (String) provider,
                "OpenAI-compatible",
                null,
                true,
                Provider.apiKey(List.of()),
                null,
                apis,
                null);
        return Provider.make(input).apply(rest);
    }

    /** Upstream {@code model = Provider.entrypoint(openaiCompatible)}: {@code model(modelID, settings)}. */
    public static final ProviderPackage.Model model = Provider.entrypoint(OpenAICompatible::openaiCompatible);
}
