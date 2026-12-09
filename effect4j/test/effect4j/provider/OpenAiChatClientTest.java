package effect4j.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.provider.ChatTypes.Message;
import effect4j.provider.ChatTypes.Request;
import effect4j.provider.ChatTypes.Usage;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenAiChatClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "";
    private volatile String contentType = "text/event-stream";

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    /** Builds an SSE body with one {@code data:} event per argument, plus blank-line separators. */
    private static String sse(String... dataLines) {
        StringBuilder sb = new StringBuilder();
        for (String d : dataLines) {
            sb.append("data: ").append(d).append("\n\n");
        }
        return sb.toString();
    }

    private static Request simpleRequest() {
        return new Request("gpt-test", List.of(Message.user("hi")), List.of(), null, null);
    }

    @Test
    void textDeltasUsageAndDoneCompleteWithStop() {
        responseBody = sse(
                "{\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}",
                "{\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",
                "{\"choices\":[],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":2}}",
                "[DONE]");
        var client = new OpenAiChatClient(baseUrl, "sk-test");

        var result = Effect.runSync(client.complete(simpleRequest()));

        assertThat(result.text()).isEqualTo("Hello");
        assertThat(result.toolCalls()).isEmpty();
        assertThat(result.finish().reason()).isEqualTo("stop");
        assertThat(result.finish().usage()).isEqualTo(new Usage(5, 2));
    }

    @Test
    void toolCallFragmentsAreJoinedIntoOneCall() {
        responseBody = sse(
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\","
                        + "\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"arguments\":\"\"}}]}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"city\\\":\"}}]}}]}",
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"Paris\\\"}\"}}]}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}",
                "[DONE]");
        var client = new OpenAiChatClient(baseUrl, "sk-test");

        var result = Effect.runSync(client.complete(simpleRequest()));

        assertThat(result.toolCalls())
                .containsExactly(new ChatTypes.ToolCall("call_1", "get_weather", "{\"city\":\"Paris\"}"));
        assertThat(result.finish().reason()).isEqualTo("tool-calls");
    }

    @Test
    void http401BecomesTypedProviderError() {
        status = 401;
        responseBody = "{\"error\":\"invalid key\"}";
        contentType = "application/json";
        var client = new OpenAiChatClient(baseUrl, "bad-key");

        Exit<OpenAiChatClient.Result, ProviderError> exit = Effect.runExit(client.complete(simpleRequest()));

        if (exit instanceof Exit.Failure<OpenAiChatClient.Result, ProviderError> f) {
            assertThat(f.error().tag()).isEqualTo("Http");
            assertThat(f.error().status()).isEqualTo(401);
            assertThat(f.error().message()).contains("401");
        } else {
            fail("expected Failure but got " + exit);
        }
    }

    @Test
    void requestBodyAndAuthorizationHeaderAreSent() throws Exception {
        responseBody = sse("[DONE]");
        var client = new OpenAiChatClient(baseUrl, "sk-test");

        Effect.runSync(client.complete(simpleRequest()));

        JsonNode body = JSON.readTree(lastBody.get());
        assertThat(body.path("model").asText()).isEqualTo("gpt-test");
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("messages").get(0).path("role").asText()).isEqualTo("user");
        assertThat(lastAuth.get()).isEqualTo("Bearer sk-test");
    }
}
