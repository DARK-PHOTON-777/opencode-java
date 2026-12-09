package opencode.ai.route;

import static effect4j.test.Expect.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code ai/test/endpoint.test.ts}. The TS {@code request()} helper ({@code ai.request} over an OpenAI chat
 * model) only supplies the request argument; these endpoint paths never read it, so it is passed as {@code null}
 * until the AI request builder is ported.
 */
class EndpointTest {

    @Nested
    @DisplayName("Endpoint")
    class EndpointSuite {

        @Test
        @DisplayName("appends a static path to the model's baseURL")
        void appendsAStaticPathToTheModelsBaseURL() {
            var url = Endpoint.render(
                    Endpoint.path("/chat", "https://api.example.test/v1/", null),
                    new Endpoint.Input<>(null, Map.of()));

            expect(url.toString()).toBe("https://api.example.test/v1/chat");
        }

        @Test
        @DisplayName("endpoint query params are appended to the rendered URL")
        void endpointQueryParamsAreAppendedToTheRenderedURL() {
            var url = Endpoint.render(
                    Endpoint.path("/chat?alt=sse", "https://custom.example.test/root/",
                            Map.of("api-version", "2026-01-01", "alt", "json")),
                    new Endpoint.Input<>(null, Map.of()));

            expect(url.toString()).toBe("https://custom.example.test/root/chat?alt=json&api-version=2026-01-01");
        }

        @Test
        @DisplayName("path may be a function of the validated body")
        void pathMayBeAFunctionOfTheValidatedBody() {
            var url = Endpoint.render(
                    Endpoint.<Map<String, String>, Object>path(
                            input -> "/model/" + URLEncoder.encode(input.body().get("modelId"), StandardCharsets.UTF_8)
                                    + "/converse-stream",
                            "https://bedrock-runtime.us-east-1.amazonaws.com"),
                    new Endpoint.Input<>(null, Map.of("modelId", "us.amazon.nova-micro-v1:0")));

            expect(url.toString()).toBe(
                    "https://bedrock-runtime.us-east-1.amazonaws.com/model/us.amazon.nova-micro-v1%3A0/converse-stream");
        }
    }
}
