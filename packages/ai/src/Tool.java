package opencode.ai;

import effect4j.Effect;
import effect4j.Schema;
import effect4j.Tagged;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolDefinitionInput;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolOutput;

/**
 * Port of {@code ai/src/tool.ts}. A tool bundles its name, description, input and output schemas and an optional
 * {@code execute} handler. The input and output are either an Effect {@link Schema} (decoded and encoded around the
 * handler) or a plain JSON Schema map (passed through unchanged, the form an MCP tool's schema takes).
 *
 * <p>Upstream's {@code tool(...)} and {@code build} are {@link #tool}; {@code compiled} derives the codecs and the
 * {@link ToolDefinition} once per tool object; {@code toEntry}, {@code toDefinitions} and {@code project} are the wire
 * helpers. Upstream {@code ToolFailure} is the {@link ToolFailure} record (its {@code Tool.Error} tag).
 */
public record Tool(String name, String description, Object input, Object output, Executor execute,
        ToModelOutput toModelOutput, Object freeform) {

    /** The handler run for a call: the decoded input and call context give an encoded output or a {@link ToolFailure}. */
    @FunctionalInterface
    public interface Executor {
        Effect<Object, ToolFailure> run(Object input, ToolCallContext context);
    }

    /** Upstream {@code ToolExecuteContext}: the call's id, name and namespace. */
    public record ToolCallContext(String id, String name, String namespace) {
        public ToolCallContext(String id, String name) {
            this(id, name, null);
        }
    }

    /** Upstream {@code ToolFailure extends Tool.Error}: the message the model gets back as an error result. */
    public record ToolFailure(String message) implements Tagged {
        @Override
        public String _tag() {
            return "Tool.Error";
        }
    }

    /** Upstream {@code ToolModelOutputInput}: the call's id, decoded input and encoded output. */
    public record ToModelOutputInput(String id, Object input, Object output) {}

    /** Upstream {@code toModelOutput}: the content parts the model sees for an output. */
    @FunctionalInterface
    public interface ToModelOutput {
        List<Object> apply(ToModelOutputInput input);
    }

    /** What a tool's fields compile to (upstream {@code CompiledTool}). */
    public record CompiledTool(
            java.util.function.Function<Object, Effect<Object, Object>> decode,
            java.util.function.Function<Object, Effect<Object, Object>> encode,
            boolean legacyResult,
            ToolDefinition definition) {}

    /** Builds a tool, compiling it now so an invalid {@code freeform} or an unrepresentable schema fails here. */
    public static Tool tool(String name, String description, Object input) {
        return tool(name, description, input, null, null, null, null);
    }

    /** Full form of upstream {@code tool({...})}. */
    public static Tool tool(String name, String description, Object input, Object output, Executor execute,
            ToModelOutput toModelOutput, Object freeform) {
        Tool built = new Tool(name, description, input, output, execute, toModelOutput, freeform);
        compiled(built);
        return built;
    }

    /** A tool with an {@code execute} handler, which the loop and {@code ToolRuntime.dispatch} can run. */
    public boolean executable() {
        return execute != null;
    }

    private static final Map<Tool, CompiledTool> COMPILED = Collections.synchronizedMap(new WeakHashMap<>());

    /** A tool's codecs and {@link ToolDefinition}, derived from its fields once per tool object. */
    public static CompiledTool compiled(Tool tool) {
        return COMPILED.computeIfAbsent(tool, Tool::compile);
    }

    /** Whether a request or message tool entry is a {@code Tool} rather than a tool definition or namespace. */
    public static boolean isTool(Object item) {
        return item instanceof Tool;
    }

    /** The wire entry for a {@code Tool} or tool entry input. */
    public static ToolEntry toEntry(Object item) {
        return isTool(item) ? compiled((Tool) item).definition() : ToolEntry.make(item);
    }

    /** The {@link ToolDefinition} list for {@code tools}, in array order. */
    public static List<ToolDefinition> toDefinitions(List<Tool> tools) {
        return tools.stream().map(t -> compiled(t).definition()).toList();
    }

    /** The {@link ToolOutput} for a tool's encoded result: {@code toModelOutput}'s content, or a string result as text. */
    public static ToolOutput project(Tool tool, Object input, String id, Object output) {
        List<Object> content = tool.toModelOutput() != null
                ? tool.toModelOutput().apply(new ToModelOutputInput(id, input, output))
                : output instanceof String s ? List.of(Map.of("type", "text", "text", s)) : List.of();
        return ToolOutput.make(output, content);
    }

    private static CompiledTool compile(Tool tool) {
        Object input = tool.input();
        Object output = tool.output();
        Map<String, Object> outputSchema = output instanceof Schema<?> s ? toJsonSchema(s) : asMap(output);
        if (!(input instanceof Schema<?>)) {
            ToolDefinition definition = definition(tool, asMap(input), outputSchema);
            return new CompiledTool(Effect::succeed, Effect::succeed, tool.toModelOutput() == null, definition);
        }
        @SuppressWarnings("unchecked")
        Schema<Object> inputSchema = (Schema<Object>) input;
        java.util.function.Function<Object, Effect<Object, Object>> encode = output instanceof Schema<?> o
                ? value -> Schema.encodeUnknownEffect(o, value).mapError(e -> (Object) e)
                : value -> Effect.succeed(value == null ? "null" : value);
        return new CompiledTool(
                value -> Schema.decodeUnknownEffect(inputSchema, value).mapError(e -> (Object) e),
                encode,
                false,
                definition(tool, toJsonSchema(inputSchema), outputSchema));
    }

    private static ToolDefinition definition(Tool tool, Map<String, Object> inputSchema, Map<String, Object> outputSchema) {
        if (tool.freeform() != null && ToolDefinition.freeformField(inputSchema, asMap(tool.freeform())) == null)
            throw new IllegalArgumentException(
                    "A freeform tool needs exactly one parameter, a required string");
        return ToolDefinition.of(new ToolDefinitionInput(tool.name(), tool.description(), inputSchema, outputSchema,
                tool.freeform(), null, null));
    }

    /**
     * An Effect schema's JSON Schema. The Java port of Effect has no JSON Schema generator, so a schema input must be
     * given as a JSON Schema map instead; anything else fails here rather than sending the model an empty schema.
     */
    private static Map<String, Object> toJsonSchema(Schema<?> schema) {
        throw new IllegalArgumentException("Effect schema has no JSON Schema generator; pass the tool's JSON Schema: " + schema);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value == null ? null : (Map<String, Object>) value;
    }
}
