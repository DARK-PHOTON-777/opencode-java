package effect4j.provider;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

public final class ChatTypes {
    private ChatTypes() {}

    public record ToolCall(String id, String name, String argumentsJson) {}

    public record ToolSpec(String name, String description, JsonNode parametersSchema) {}

    public record Message(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
        public static Message system(String text) {
            return new Message("system", text, List.of(), null);
        }

        public static Message user(String text) {
            return new Message("user", text, List.of(), null);
        }

        public static Message assistant(String text, List<ToolCall> calls) {
            return new Message("assistant", text, calls == null ? List.of() : calls, null);
        }

        public static Message tool(String toolCallId, String content) {
            return new Message("tool", content, List.of(), toolCallId);
        }
    }

    public record Usage(int promptTokens, int completionTokens) {}

    public record Request(String model, List<Message> messages, List<ToolSpec> tools, Double temperature, Integer maxTokens) {}

    public sealed interface Event permits TextDelta, ToolCallComplete, Finish {}

    public record TextDelta(String text) implements Event {}

    public record ToolCallComplete(ToolCall call) implements Event {}

    public record Finish(String reason, Usage usage) implements Event {}
}
