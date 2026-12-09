package opencode.ai;

import com.fasterxml.jackson.databind.JsonNode;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.provider.ChatTypes.ToolSpec;
import java.util.List;

/** Reduced port of tool.ts: a named tool with a JSON schema and an executor returning text. */
public record Tool(String name, String description, JsonNode inputSchema, Executor execute) {

    @FunctionalInterface
    public interface Executor {
        Effect<String, ToolFailure> run(JsonNode input, ToolCallContext ctx);
    }

    public record ToolCallContext(String id, String name) {}

    public record ToolFailure(String message) implements Tagged {
        @Override
        public String _tag() {
            return "Tool.Error";
        }
    }

    public static ToolSpec toSpec(Tool tool) {
        return new ToolSpec(tool.name(), tool.description(), tool.inputSchema());
    }

    public static List<ToolSpec> toSpecs(List<Tool> tools) {
        return tools.stream().map(Tool::toSpec).toList();
    }
}
