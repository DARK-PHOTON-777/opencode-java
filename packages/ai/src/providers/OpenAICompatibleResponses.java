package opencode.ai.providers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.Api;
import opencode.ai.Provider;
import opencode.ai.ProviderPackage;
import opencode.ai.protocols.OpenResponses;

/**
 * Upstream {@code ai/src/providers/openai-compatible-responses.ts} ({@code export * as OpenAICompatibleResponses}).
 *
 * <p>A host that serves Open Responses at {@code baseURL}. Unlike {@link OpenAICompatible}, the base URL is not
 * required by the provider; the API's own base URL is used when none is set. The API key is optional, as there.
 */
public final class OpenAICompatibleResponses {
    private OpenAICompatibleResponses() {}

    /** Upstream {@code openaiCompatibleResponses({ provider, ...settings })}. */
    public static Provider.Instance openaiCompatibleResponses(Map<String, Object> settings) {
        Map<String, Object> rest = new LinkedHashMap<>(settings == null ? Map.of() : settings);
        Object provider = rest.remove("provider");

        Map<String, Object> apis = new LinkedHashMap<>();
        apis.put("language", OpenResponses.API.with(new Api.LanguagePatch(
                null, null, null, null, OpenResponsesOptions.statelessResponses, null, null, null)));

        Provider.Input input = new Provider.Input(
                provider == null ? "openai-compatible" : (String) provider,
                null,
                null,
                false,
                Provider.apiKey(List.of()),
                null,
                apis,
                null);
        return Provider.make(input).apply(rest);
    }

    /** Upstream {@code model = Provider.entrypoint(openaiCompatibleResponses)}. */
    public static final ProviderPackage.Model model =
            Provider.entrypoint(OpenAICompatibleResponses::openaiCompatibleResponses);
}
