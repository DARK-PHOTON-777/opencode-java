package opencode.ai.schema;

import effect4j.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Upstream {@code ai/src/schema/tools.ts}.
 *
 * {@code ToolResultValue} is a tagged union on {@code type} (json | text | error | content); the Java form is one record
 * whose {@code value} is any value (for {@code content}, a list of {@code opencode.schema.Tool.Content}).
 * {@code Freeform} is {@code opencode.schema.Tool.Freeform}. Tool entries are the sealed {@link ToolEntry}.
 * Upstream {@code Tool.toEntry} and {@code Tool.ToolChangesInput} live in the sibling {@code opencode.ai.Tool} (not on disk yet).
 */
public final class Tools {
    private Tools() {}

    private static final Set<String> RESULT_TYPES = Set.of("json", "text", "error", "content");

    /** A tool result: a tagged value. {@code type} is json, text, error or content. */
    public record ToolResultValue(String type, Object value) {
        public ToolResultValue {
            if (!RESULT_TYPES.contains(type)) throw new IllegalArgumentException("Invalid ToolResultValue type: " + type);
        }

        /**
         * Canonical guard (upstream {@code Schema.is(ToolResultValue)}): a {@code ToolResultValue}, or a plain object with a
         * known {@code type} and a {@code value} that matches it. {@code content} values must be {@code Tool.Content} parts
         * (a text part with {@code text}, or a file part with {@code uri} and {@code mime}); extra fields are allowed.
         */
        public static boolean isToolResultValue(Object value) {
            if (value instanceof ToolResultValue) return true;
            if (!(value instanceof Map<?, ?> m) || !(m.get("type") instanceof String type) || !m.containsKey("value"))
                return false;
            if (!RESULT_TYPES.contains(type)) return false;
            if (!type.equals("content")) return true;
            if (!(m.get("value") instanceof List<?> items)) return false;
            for (Object item : items) if (!isContent(item)) return false;
            return true;
        }

        /** {@code Tool.Content}: a text part or a file part. */
        static boolean isContent(Object item) {
            if (!(item instanceof Map<?, ?> part)) return false;
            if ("text".equals(part.get("type"))) return part.get("text") instanceof String;
            if ("file".equals(part.get("type")))
                return part.get("uri") instanceof String && part.get("mime") instanceof String;
            return false;
        }

        /** Wraps a raw value, reusing it when already canonical; {@code content} takes a list and falls back to empty. */
        public static ToolResultValue make(Object value, String type) {
            if (value instanceof ToolResultValue canonical) return canonical;
            if (isToolResultValue(value)) {
                Map<?, ?> m = (Map<?, ?>) value;
                return new ToolResultValue((String) m.get("type"), m.get("value"));
            }
            String t = type == null ? "json" : type;
            if (t.equals("content")) return new ToolResultValue(t, value instanceof List<?> ? value : List.of());
            return new ToolResultValue(t, value);
        }

        public static ToolResultValue make(Object value) {
            return make(value, "json");
        }
    }

    /** Structured output plus content parts of a tool call. */
    public record ToolOutput(Object structured, List<Object> content) {
        public static ToolOutput make(Object structured, List<Object> content) {
            return new ToolOutput(structured, content == null ? List.of() : content);
        }

        public static ToolOutput make(Object structured) {
            return make(structured, List.of());
        }

        /** Converts a result value to output; an error result has no output ({@code null}). */
        public static ToolOutput fromResultValue(ToolResultValue result) {
            return switch (result.type()) {
                case "json" -> new ToolOutput(result.value(), List.of());
                case "text" -> new ToolOutput(Map.of(), List.of(Map.of("type", "text", "text", toolResultText(result.value()))));
                case "content" -> new ToolOutput(Map.of(), asList(result.value()));
                default -> null;
            };
        }

        /** Converts output to the smallest matching result value. */
        public static ToolResultValue toResultValue(ToolOutput output) {
            if (output.content().isEmpty()) return new ToolResultValue("json", output.structured());
            if (output.content().size() == 1 && output.content().get(0) instanceof Map<?, ?> part && "text".equals(part.get("type")))
                return new ToolResultValue("text", part.get("text"));
            return new ToolResultValue("content", output.content());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    /** Raw text for a tool result value: strings as-is, otherwise JSON, falling back to {@code String.valueOf}. */
    private static String toolResultText(Object value) {
        if (value instanceof String s) return s;
        try {
            Object encoded = opencode.ai.utils.Json.encodeJson(value);
            return encoded == null ? String.valueOf(value) : String.valueOf(encoded);
        } catch (RuntimeException e) {
            return String.valueOf(value);
        }
    }

    /**
     * Raw-text wire encoding for a tool with one required string parameter (or the one its {@code field} names).
     * Upstream {@code Freeform = Tool.Freeform}.
     */
    public static final Schema<Object> Freeform = opencode.schema.Tool.Freeform;

    /** Input for a tool definition: all fields but {@code type}, which is always {@code "tool"}. */
    public record ToolDefinitionInput(
            String name,
            String description,
            Map<String, Object> inputSchema,
            Map<String, Object> outputSchema,
            Object freeform,
            Options.CacheHint cache,
            Map<String, Object> native_) {}

    /** A tool sent to the model: name, description, JSON input schema, and optional extras. */
    public record ToolDefinition(
            String type,
            String name,
            String description,
            Map<String, Object> inputSchema,
            Map<String, Object> outputSchema,
            Object freeform,
            Options.CacheHint cache,
            Map<String, Object> native_) implements ToolEntry {

        /** Upstream {@code new ToolDefinition(input)}: sets {@code type} to {@code "tool"}. */
        public static ToolDefinition of(ToolDefinitionInput input) {
            return new ToolDefinition("tool", input.name(), input.description(), input.inputSchema(), input.outputSchema(),
                    input.freeform(), input.cache(), input.native_());
        }

        /** Normalizes tool definition input into the canonical {@code ToolDefinition}. */
        public static ToolDefinition make(Object input) {
            if (input instanceof ToolDefinition d) return d;
            return of((ToolDefinitionInput) input);
        }

        /**
         * The parameter a freeform call fills, when it is a required string: the one the format's {@code field} names,
         * otherwise the input schema's only property. Returns {@code null} when there is none.
         */
        public static String freeformField(Map<String, Object> schema, Map<String, Object> freeform) {
            Object properties = schema.get("properties");
            Map<?, ?> props = properties instanceof Map<?, ?> m ? m : Map.of();
            Object fieldName = freeform == null ? null : freeform.get("field");
            if (fieldName == null && props.size() != 1) return null;
            for (Map.Entry<?, ?> entry : props.entrySet()) {
                String name = String.valueOf(entry.getKey());
                if (!name.equals(fieldName == null ? name : String.valueOf(fieldName))) continue;
                if (!(entry.getValue() instanceof Map<?, ?> property) || !"string".equals(property.get("type"))) return null;
                Object required = schema.get("required");
                return required instanceof List<?> list && list.contains(name) ? name : null;
            }
            return null;
        }
    }

    /** Input for a tool namespace: a named group of tools. */
    public record ToolNamespaceInput(String name, String description, List<Object> tools) {}

    /** A namespace entry input; {@code type} is {@code "namespace"}. */
    public record ToolNamespaceEntryInput(String type, String name, String description, List<Object> tools) {}

    /** A named group of tools sent together. */
    public record ToolNamespace(String type, String name, String description, List<ToolEntry> tools) implements ToolEntry {
        public static ToolNamespace make(Object input) {
            if (input instanceof ToolNamespace ns) {
                return new ToolNamespace("namespace", ns.name(), ns.description(), ns.tools());
            }
            List<Object> raw = input instanceof ToolNamespaceEntryInput e ? e.tools() : ((ToolNamespaceInput) input).tools();
            String name = input instanceof ToolNamespaceEntryInput e ? e.name() : ((ToolNamespaceInput) input).name();
            String description = input instanceof ToolNamespaceEntryInput e ? e.description() : ((ToolNamespaceInput) input).description();
            List<ToolEntry> tools = new ArrayList<>();
            for (Object tool : raw) tools.add(ToolEntry.make(tool));
            return new ToolNamespace("namespace", name, description, tools);
        }
    }

    /** A tool entry: a definition or a namespace. */
    public sealed interface ToolEntry permits ToolDefinition, ToolNamespace {
        String type();

        String name();

        /** Upstream {@code ToolEntry.make}: a namespace input becomes a namespace, anything else a definition. */
        static ToolEntry make(Object input) {
            if (input instanceof ToolEntry entry) return entry;
            if (input instanceof ToolNamespaceEntryInput || (input instanceof Map<?, ?> m && "namespace".equals(m.get("type"))))
                return ToolNamespace.make(input);
            return ToolDefinition.make(input);
        }
    }

    /**
     * Upstream {@code ToolChangesInput} (tool.ts): tools to add (a {@code Tool} or entry input) and tools to remove (a name
     * or a tool with {@code name}). Defined here so the message normalizer can read it before the sibling tool module lands.
     */
    public record ToolChangesInput(List<Object> add, List<Object> remove) {}

    /** Tools changed at a point in the conversation: {@code add} appends or redefines by name, {@code remove} drops by name. */
    public record ToolChanges(List<ToolEntry> add, List<String> remove) {}
}
