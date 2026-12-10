package opencode.ai;

import static effect4j.test.Expect.expect;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import opencode.ai.schema.Options;
import opencode.ai.providers.OpenAICompatible;
import opencode.ai.providers.openaicompatible.Responses;
import opencode.ai.schema.Errors.ProviderConfigurationError;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code packages/ai/test/provider-package.test.ts}: 27 cases ({@code test}), titles verbatim, in the same two
 * {@code describe} groups.
 *
 * <p>Translated and enabled: the OpenAI-compatible Responses mapping and the OpenAI-compatible base URL requirement (both
 * owned by this batch). The other cases need the provider packages of later batches (alibaba, moonshot, openrouter,
 * digitalocean, venice, cohere, minimax, zai, zai-coding-plan, deepinfra, cloudflare-*, xai, anthropic, anthropic-compatible,
 * openai, azure, google, google-vertex, amazon-bedrock). Their bodies are not translated yet.
 */
class ProviderPackageTest {

    @Nested
    @DisplayName("provider package entrypoints")
    class Entrypoints {
        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/alibaba.ts (+ alibaba/chat, messages, responses); body not translated")
        @DisplayName("maps Alibaba API entrypoints onto explicit regional routes")
        void alibaba() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/moonshot.ts (+ moonshot/chat, messages, responses); body not translated")
        @DisplayName("maps Moonshot API entrypoints onto provider-owned routes")
        void moonshot() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/openrouter.ts, digitalocean.ts, venice.ts (Responses entrypoints); body not translated")
        @DisplayName("maps OpenRouter, DigitalOcean and Venice Responses entrypoints onto provider-owned routes")
        void openRouterDigitalOceanVenice() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/cohere.ts (+ cohere/chat); body not translated")
        @DisplayName("maps Cohere entrypoints onto native and compatibility routes")
        void cohere() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/minimax.ts (+ minimax/messages, chat, responses); body not translated")
        @DisplayName("maps MiniMax API entrypoints onto provider-owned routes")
        void minimax() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/zai.ts and zai-coding-plan.ts (+ subpaths); body not translated")
        @DisplayName("maps ZAI and Coding Plan entrypoints onto distinct provider-owned routes")
        void zai() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/deepinfra.ts; body not translated")
        @DisplayName("maps DeepInfra package settings onto its native executable model")
        void deepInfra() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/cloudflare-ai-gateway.ts and cloudflare-workers-ai.ts; body not translated")
        @DisplayName("maps Cloudflare package settings onto provider-owned models")
        void cloudflare() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/openrouter.ts and xai.ts; body not translated")
        @DisplayName("maps OpenRouter and xAI package settings onto executable models")
        void openRouterAndXai() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/openai.ts (the OpenAI package model); body not translated")
        @DisplayName("maps package settings onto the executable model")
        void openAIPackageSettings() {}

        @Test
        @DisplayName("maps OpenAI-compatible Responses settings onto the executable model")
        void openAICompatibleResponses() {
            ProviderPackage.Model entrypoint = Responses.model;
            Model selected = entrypoint.apply("custom-model", Map.of(
                    "apiKey", "fixture",
                    "baseURL", "https://responses.example.test/v1",
                    "provider", "example",
                    "headers", Map.of("x-application", "opencode"),
                    "body", Map.of("service_tier", "priority"),
                    "reasoningEffort", "low",
                    "store", true));

            expect(String.valueOf(selected.provider())).toBe("example");
            Api.View api = (Api.View) selected.fields().get("api");
            expect(api.name()).toBe("responses");
            Api.Http record = (Api.Http) ApiInternal.internal(api);
            expect(record.baseURL()).toBe("https://responses.example.test/v1");
            expect(record.path()).toBe("/responses");
            Options.RequestOptions options = (Options.RequestOptions) selected.fields().get("options");
            expect(options.headers()).toEqual(Map.of("x-application", "opencode"));
            expect(options.body()).toEqual(Map.of("service_tier", "priority"));
            expect(options.native_()).toEqual(Map.of(
                    "reasoningEffort", "low",
                    "store", true,
                    "include", List.of("reasoning.encrypted_content")));
        }

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/anthropic-compatible.ts (and protocols/anthropic-messages.ts, Endpoint render); body not translated")
        @DisplayName("maps Anthropic-compatible settings onto the executable model")
        void anthropicCompatible() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/anthropic.ts; body not translated")
        @DisplayName("maps Anthropic provider options onto the executable model")
        void anthropicOptions() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/anthropic-compatible.ts; body not translated")
        @DisplayName("requires an Anthropic-compatible base URL when the model is made")
        void anthropicCompatibleRequiresBaseURL() {}

        @Test
        @DisplayName("requires an OpenAI-compatible base URL when the model is made")
        void openAICompatibleRequiresBaseURL() {
            ProviderConfigurationError error = assertThrows(ProviderConfigurationError.class,
                    () -> OpenAICompatible.model.apply("compatible-model", Map.of("apiKey", "fixture")));
            expect(error.provider()).toBe("openai-compatible");
            expect(error.getMessage()).toBe("OpenAI-compatible providers require a baseURL");
        }

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/anthropic.ts and anthropic-compatible.ts; body not translated")
        @DisplayName("rejects conflicting Anthropic-compatible auth settings when the model is made")
        void rejectsConflictingAnthropicAuth() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/openai.ts (organization and project headers); body not translated")
        @DisplayName("maps legacy OpenAI organization and project settings to headers")
        void legacyOpenAIHeaders() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/azure.ts (+ azure subpaths); body not translated")
        @DisplayName("selects Azure API entrypoints with the same model contract")
        void selectsAzure() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/azure.ts; body not translated")
        @DisplayName("constructs Azure deployment URLs and preserves custom gateway URLs")
        void constructsAzureUrls() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/google.ts; body not translated")
        @DisplayName("maps Google package settings onto the Gemini model")
        void googleSettings() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/google-vertex.ts (+ subpaths); body not translated")
        @DisplayName("selects Vertex entrypoints with the same model contract")
        void selectsVertex() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/google-vertex.ts (Interactions); body not translated")
        @DisplayName("maps Vertex Interactions package settings onto the shared protocol")
        void vertexInteractions() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/google-vertex.ts (auth checks); body not translated")
        @DisplayName("rejects conflicting Vertex auth settings when the model is made")
        void rejectsConflictingVertexAuth() {}
    }

    @Nested
    @DisplayName("provider package settings")
    class Settings {
        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/amazon-bedrock.ts; body not translated")
        @DisplayName("reads Bedrock regions from settings, then credentials, then the environment")
        void bedrockRegions() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/amazon-bedrock.ts; body not translated")
        @DisplayName("checks Bedrock auth modes against apiKey and AWS_BEARER_TOKEN_BEDROCK")
        void bedrockAuthModes() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/google-vertex.ts (projects, locations, Express Mode); body not translated")
        @DisplayName("reads Vertex projects, locations and Express Mode keys with the previous precedence")
        void vertexPrecedence() {}

        @Test
        @Disabled("needs: opencode/packages/ai/src/providers/groq.ts, openai.ts, amazon-bedrock.ts, alibaba.ts; body not translated")
        @DisplayName("keeps the previous connection keys")
        void keepsConnectionKeys() {}
    }
}
