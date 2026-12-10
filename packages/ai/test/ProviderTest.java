package opencode.ai;

import static effect4j.test.Expect.expect;

import java.util.Map;
import java.util.function.Function;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Options;
import opencode.ai.protocols.OpenAIChat;
import opencode.ai.protocols.OpenAIImages;
import opencode.ai.protocols.OpenAIResponses;
import opencode.ai.protocols.SystemOne;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Upstream {@code packages/ai/test/provider.test.ts}: 12 cases ({@code it.effect}), titles verbatim, in the same
 * {@code describe} groups.
 *
 * <p>Every case reads the {@code local} provider, which serves the sibling OpenAI Responses, images and System One APIs
 * (protocols batch, not ported yet), so the {@code Provider.make} cases are {@code @Disabled} for that. The HTTP cases also
 * need the request harness. The cloud cases need the provider packages of later batches; their bodies are not translated.
 */
class ProviderTest {
    private static final String NEEDS_SIBLINGS =
            "needs: opencode/packages/ai/src/protocols/openai-responses.ts, openai-images.ts, system-one.ts (sibling batches)";
    private static final String NEEDS_HTTP =
            "needs: opencode/packages/ai/test/lib/http.ts (dynamicResponse/observe) and route/executor.ts; body not translated";
    private static final String NEEDS_CLOUD =
            "needs: opencode/packages/ai/src/providers/{amazon-bedrock,google,google-vertex,openai,xai}.ts (later batches); body not translated";

    // Upstream `local`: a host with chat completions and Responses as language APIs, plus images and System One.
    static final Function<Map<String, Object>, Provider.Instance> local = Provider.make(new Provider.Input(
            "local",
            null,
            "https://local.test/v1",
            false,
            Provider.apiKey("LOCAL_API_KEY"),
            null,
            apis(),
            null));

    private static Map<String, Object> apis() {
        java.util.LinkedHashMap<String, Object> apis = new java.util.LinkedHashMap<>();
        apis.put("language", java.util.List.of(
                OpenAIChat.api,
                OpenAIResponses.api.with(new Api.LanguagePatch(
                        "https://responses.test/v1", null, "open", null, null, null, null, null))));
        apis.put("image", OpenAIImages.api);
        apis.put("decision", SystemOne.api);
        return apis;
    }

    private static Api.View api(Model model) {
        return (Api.View) model.fields().get("api");
    }

    private static Options.RequestOptions options(Model model) {
        return (Options.RequestOptions) model.fields().get("options");
    }

    @Nested
    @DisplayName("Provider.make")
    class ProviderMake {
        @Test
        @Disabled(NEEDS_SIBLINGS)
        @DisplayName("builds models on the first language API unless one is named")
        void builds() {
            Provider.Instance provider = local.apply(null);
            expect(provider.id()).toBe("local");
            Model chat = provider.model("m");
            expect(chat.kind()).toBe("language");
            expect(api(chat).name()).toBe("chat-completions");
            expect(api(chat).baseURL()).toBe("https://local.test/v1");
            expect(api(chat).metadataKey()).toBe("local");
            Model responses = provider.model("m", Provider.Definition.ofApi("responses"));
            expect(api(responses).baseURL()).toBe("https://responses.test/v1");
            expect(api(responses).metadataKey()).toBe("open");
            expect(provider.image("m", Provider.Definition.ofApi("openai-images")).kind()).toBe("image");
            expect(provider.decision("m", Provider.Definition.ofApi("system-one")).kind()).toBe("decision");
        }

        @Test
        @Disabled(NEEDS_SIBLINGS)
        @DisplayName("fails with an AIError instead of building a model on another kind's API")
        void failsWithAIError() {
            // Untyped callers, such as JavaScript or config, can still name an API of another kind.
            AIError error = assertThrows(AIError.class,
                    () -> local.apply(null).model("m", Provider.Definition.ofApi("openai-images")));
            assertInstanceOf(Errors.UnsupportedOperationError.class, error.reason());
            expect(error.getMessage()).toBe("local serves no language API named openai-images");
        }

        @Test
        @Disabled(NEEDS_HTTP + " (the options assertions below are translated)")
        @DisplayName("sends connection settings and provider options")
        void sendsConnectionSettings() {
            Model model = local.apply(Map.of(
                    "apiKey", "fixture",
                    "baseURL", "https://override.test/v1",
                    "headers", Map.of("x-source", "test"),
                    "body", Map.of("extra", true),
                    "native", Map.of("user", "someone", "query", Map.of("v", "2"))))
                    .model("m", Provider.Definition.ofApi("responses"));
            expect(api(model).baseURL()).toBe("https://override.test/v1");
            expect(options(model).headers()).toEqual(Map.of("x-source", "test"));
            expect(options(model).body()).toEqual(Map.of("extra", true));
            // As before, `query` is not a connection setting.
            expect(options(model).native_()).toEqual(Map.of("user", "someone", "query", Map.of("v", "2")));
        }

        @Test
        @Disabled(NEEDS_SIBLINGS)
        @DisplayName("sends every other package settings key as a provider option")
        void sendsEveryOtherKey() {
            Model model = Provider.entrypoint(local).apply("m", Map.of(
                    "user", "someone",
                    "providerOptions", Map.of("query", Map.of("v", "2"))));
            expect(options(model).native_()).toEqual(Map.of("user", "someone", "query", Map.of("v", "2")));
        }

        @Test
        @Disabled(NEEDS_HTTP)
        @DisplayName("reads the API key from the environment when a request is sent")
        void readsKeyFromEnvironment() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/openai.ts and xai.ts (later batches); body not translated")
        @DisplayName("carries an API's compaction operations into its models")
        void carriesCompaction() {}

        @Test
        @Disabled(NEEDS_HTTP + "; compaction on the local API")
        @DisplayName("names a model's API in errors")
        void namesApiInErrors() {}
    }

    @Nested
    @DisplayName("cloud providers")
    class CloudProviders {
        @Test
        @Disabled(NEEDS_CLOUD)
        @DisplayName("read the region when the model is made")
        void readsRegion() {}

        @Test
        @Disabled(NEEDS_CLOUD)
        @DisplayName("throw bad settings as typed errors when the model is made")
        void throwsBadSettings() {}

        @Test
        @Disabled(NEEDS_CLOUD)
        @DisplayName("reads Google's API key from the first set of its environment variables")
        void readsGoogleKey() {}

        @Test
        @Disabled(NEEDS_CLOUD)
        @DisplayName("read Google Vertex's project and location from the environment")
        void readsVertexProject() {}
    }

    @Nested
    @DisplayName("Api.make on a provider")
    class ApiMakeOnProvider {
        @Test
        @Disabled(NEEDS_HTTP + "; Api.make streams through the AI layer")
        @DisplayName("streams a custom API's events")
        void streamsCustomEvents() {}
    }
}
