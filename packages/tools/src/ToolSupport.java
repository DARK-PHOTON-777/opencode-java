package opencode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.util.Map;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;

/**
 * Java-native helper (no upstream counterpart): builds an {@link Tool} from a JSON Schema {@link ObjectNode} and a
 * handler that works on Jackson nodes and returns text. The faithful {@code Tool} takes the schema as a JSON Schema map
 * and hands the handler the raw decoded input; this adapts both ends.
 */
public final class ToolSupport {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ToolSupport() {}

    /** A handler over a Jackson input node returning the text the model sees. */
    @FunctionalInterface
    public interface JsonExecutor {
        Effect<String, ToolFailure> run(JsonNode input, ToolCallContext context);
    }

    @SuppressWarnings("unchecked")
    public static Tool of(String name, String description, ObjectNode schema, JsonExecutor execute) {
        Map<String, Object> jsonSchema = JSON.convertValue(schema, Map.class);
        return Tool.tool(name, description, jsonSchema, null,
                (input, ctx) -> {
                    JsonNode node = input instanceof JsonNode n ? n : JSON.valueToTree(input);
                    return execute.run(node, ctx).map(text -> (Object) text);
                },
                null, null);
    }
}
