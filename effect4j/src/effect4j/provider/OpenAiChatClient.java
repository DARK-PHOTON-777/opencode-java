package effect4j.provider;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;

public final class OpenAiChatClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient http;

    public OpenAiChatClient(String baseUrl, String apiKey) {
        this(baseUrl, apiKey, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    public OpenAiChatClient(String baseUrl, String apiKey, HttpClient http) {
        String b = baseUrl;
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        this.baseUrl = b;
        this.apiKey = apiKey;
        this.http = http;
    }

    public record Result(String text, List<ChatTypes.ToolCall> toolCalls, ChatTypes.Finish finish) {}

    /// Carries a typed error through the thunk boundary.
    private static final class Fail extends RuntimeException {
        final ProviderError error;

        Fail(ProviderError error) {
            super(error.message(), null, false, false);
            this.error = error;
        }
    }

    private static ProviderError toError(Throwable t) {
        if (t instanceof Fail f) return f.error;
        if (t instanceof JsonProcessingException) return new ProviderError("Decode", String.valueOf(t.getMessage()), null);
        if (t instanceof InterruptedException) Thread.currentThread().interrupt();
        return new ProviderError("Transport", String.valueOf(t.getMessage() != null ? t.getMessage() : t), null);
    }

    public Effect<ChatTypes.Finish, ProviderError> stream(ChatTypes.Request req, Consumer<ChatTypes.Event> onEvent) {
        return Effect.tryCatch(() -> doStream(req, onEvent), OpenAiChatClient::toError);
    }

    public Effect<Result, ProviderError> complete(ChatTypes.Request req) {
        return Effect.suspend(() -> {
            StringBuilder text = new StringBuilder();
            List<ChatTypes.ToolCall> calls = new ArrayList<>();
            return this.stream(req, ev -> {
                switch (ev) {
                    case ChatTypes.TextDelta d -> text.append(d.text());
                    case ChatTypes.ToolCallComplete c -> calls.add(c.call());
                    case ChatTypes.Finish f -> { }
                }
            }).map(f -> new Result(text.toString(), List.copyOf(calls), f));
        });
    }

    private String buildBody(ChatTypes.Request req) throws JsonProcessingException {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", req.model());
        ArrayNode msgs = root.putArray("messages");
        for (ChatTypes.Message m : req.messages()) {
            ObjectNode o = msgs.addObject();
            o.put("role", m.role());
            boolean hasCalls = m.toolCalls() != null && !m.toolCalls().isEmpty();
            if (m.content() == null || (hasCalls && m.content().isEmpty())) o.putNull("content");
            else o.put("content", m.content());
            if (hasCalls) {
                ArrayNode tcs = o.putArray("tool_calls");
                for (ChatTypes.ToolCall tc : m.toolCalls()) {
                    ObjectNode t = tcs.addObject();
                    t.put("id", tc.id());
                    t.put("type", "function");
                    ObjectNode fn = t.putObject("function");
                    fn.put("name", tc.name());
                    fn.put("arguments", tc.argumentsJson());
                }
            }
            if (m.toolCallId() != null) o.put("tool_call_id", m.toolCallId());
        }
        if (req.tools() != null && !req.tools().isEmpty()) {
            ArrayNode ts = root.putArray("tools");
            for (ChatTypes.ToolSpec s : req.tools()) {
                ObjectNode t = ts.addObject();
                t.put("type", "function");
                ObjectNode fn = t.putObject("function");
                fn.put("name", s.name());
                if (s.description() != null) fn.put("description", s.description());
                if (s.parametersSchema() != null) fn.set("parameters", s.parametersSchema());
            }
        }
        root.put("stream", true);
        root.putObject("stream_options").put("include_usage", true);
        if (req.temperature() != null) root.put("temperature", req.temperature());
        if (req.maxTokens() != null) root.put("max_tokens", req.maxTokens());
        return MAPPER.writeValueAsString(root);
    }

    private static final class Acc {
        String id;
        String name;
        final StringBuilder args = new StringBuilder();
    }

    private ChatTypes.Finish doStream(ChatTypes.Request req, Consumer<ChatTypes.Event> onEvent) throws Exception {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(buildBody(req), StandardCharsets.UTF_8));
        if (apiKey != null && !apiKey.isBlank()) rb.header("Authorization", "Bearer " + apiKey);

        HttpResponse<InputStream> resp = http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = resp.body()) {
            int status = resp.statusCode();
            if (status < 200 || status >= 300) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (body.length() > 500) body = body.substring(0, 500);
                throw new Fail(new ProviderError("Http", "HTTP " + status + ": " + body, status));
            }

            TreeMap<Integer, Acc> accs = new TreeMap<>();
            String[] reason = {null};
            ChatTypes.Usage[] usage = {null};
            boolean[] done = {false};
            boolean[] flushed = {false};

            Sse.read(in, ev -> {
                if (done[0]) return;
                String data = ev.data();
                if (data == null || data.isBlank()) return;
                if (data.trim().equals("[DONE]")) {
                    done[0] = true;
                    return;
                }
                JsonNode chunk;
                try {
                    chunk = MAPPER.readTree(data);
                } catch (JsonProcessingException e) {
                    throw new Fail(new ProviderError("Decode", String.valueOf(e.getMessage()), null));
                }
                JsonNode u = chunk.get("usage");
                if (u != null && u.isObject()) {
                    usage[0] = new ChatTypes.Usage(u.path("prompt_tokens").asInt(0), u.path("completion_tokens").asInt(0));
                }
                JsonNode choices = chunk.get("choices");
                if (choices == null || !choices.isArray() || choices.isEmpty()) return;
                JsonNode choice = choices.get(0);
                JsonNode delta = choice.get("delta");
                if (delta != null && delta.isObject()) {
                    JsonNode content = delta.get("content");
                    if (content != null && content.isTextual() && !content.asText().isEmpty()) {
                        onEvent.accept(new ChatTypes.TextDelta(content.asText()));
                    }
                    JsonNode tcs = delta.get("tool_calls");
                    if (tcs != null && tcs.isArray()) {
                        int pos = 0;
                        for (JsonNode tc : tcs) {
                            int idx = tc.hasNonNull("index") ? tc.get("index").asInt() : pos;
                            pos++;
                            Acc a = accs.computeIfAbsent(idx, k -> new Acc());
                            if (tc.hasNonNull("id")) a.id = tc.get("id").asText();
                            JsonNode fn = tc.get("function");
                            if (fn != null) {
                                if (fn.hasNonNull("name")) a.name = fn.get("name").asText();
                                if (fn.hasNonNull("arguments")) a.args.append(fn.get("arguments").asText());
                            }
                        }
                    }
                }
                JsonNode fr = choice.get("finish_reason");
                if (fr != null && fr.isTextual()) {
                    reason[0] = switch (fr.asText()) {
                        case "stop" -> "stop";
                        case "tool_calls" -> "tool-calls";
                        case "length" -> "length";
                        default -> "other";
                    };
                    if (!flushed[0]) {
                        flushed[0] = true;
                        for (var e : accs.entrySet()) {
                            Acc a = e.getValue();
                            String id = a.id != null ? a.id : "call_" + e.getKey();
                            String args = a.args.length() == 0 ? "{}" : a.args.toString();
                            onEvent.accept(new ChatTypes.ToolCallComplete(
                                    new ChatTypes.ToolCall(id, a.name == null ? "" : a.name, args)));
                        }
                    }
                }
            });

            ChatTypes.Finish finish = new ChatTypes.Finish(reason[0] == null ? "other" : reason[0], usage[0]);
            onEvent.accept(finish);
            return finish;
        }
    }
}
