package opencode.ai.protocols;

// Port of ai/src/protocols/openai-freeform.ts (`export * as OpenAIFreeform`).
//
// Freeform tools as OpenAI custom tools, shared by Responses and Chat Completions:
// https://platform.openai.com/docs/guides/function-calling#custom-tools
// Calls keep the normal `{ field: raw }` input everywhere else; only the wire carries raw text.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import opencode.ai.ToolUpdates;
import opencode.ai.protocols.utils.ToolStream;
import opencode.ai.protocols.utils.ToolStream.PendingTool;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.utils.Record;

public final class OpenAIFreeform {
    private OpenAIFreeform() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The other parameters of a custom tool, set on a first line. */
    public record OptionField(String name, JsonNode schema, boolean required) {}

    /** How to write the line (`description`) and the grammar for the line and raw text, when the model takes Lark. */
    public record Options(List<OptionField> fields, String description, String grammar) {}

    /** A custom tool: its required string parameter, the freeform format, and optional other parameters. */
    /** `format` is the tool's `freeform` map: `type` ("text" | "lark" | "regex"), optional `field`, `pattern`, `grammar`. */
    public record Custom(String field, Map<String, Object> format, Options options) {}

    /** A grammar to send: `syntax` is "lark" | "regex" | "text"-less formats; `definition` is the grammar text. */
    public record Grammar(String syntax, String definition) {}

    /** Result of {@link #parse}: JSON arguments, and the saved line when there was one. */
    public record Parsed(String input, String header) {}

    /** Result of {@link #close}. */
    public record Closed<K>(Map<K, PendingTool> tools, List<StreamEvent> events) {}

    // The other parameters go on a first line as a JSON object, `// @options: {"timeout": 5000}`, then the field's text.
    // It is a JavaScript comment, so the line reads naturally before code.
    public static final String PREFIX = "// @options:";

    private static final String STREAM_END = "\"}";

    /**
     * How a tool goes out: a custom tool when it declares `freeform` in a format the model accepts (`formats`; none
     * when unset), with its required string parameter. Other parameters need a grammar for their values, and a raw
     * text body when the model can't take Lark; otherwise the tool stays a JSON tool.
     */
    public static Custom resolve(ToolDefinition tool, List<String> formats) {
        Map<String, Object> freeform = asStringMap(tool.freeform());
        String field = freeform == null ? null : ToolDefinition.freeformField(tool.inputSchema(), freeform);
        if (freeform == null || tool.native_() != null || field == null) return null;
        if (!formats.contains(freeformType(freeform))) return null;
        boolean lark = formats.contains("lark");
        JsonNode inputSchema = MAPPER.valueToTree(tool.inputSchema());
        List<String> required = new ArrayList<>();
        JsonNode requiredNode = inputSchema.get("required");
        if (requiredNode != null && requiredNode.isArray()) {
            for (JsonNode r : requiredNode) required.add(r.asText());
        }
        List<OptionField> fields = new ArrayList<>();
        JsonNode properties = inputSchema.get("properties");
        if (properties != null && properties.isObject()) {
            var it = properties.fields();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getKey().equals(field)) continue;
                JsonNode schema = entry.getValue().isObject() ? entry.getValue() : MAPPER.createObjectNode();
                fields.add(new OptionField(entry.getKey(), schema, required.contains(entry.getKey())));
            }
        }
        if (fields.isEmpty()) return new Custom(field, freeform, null);
        List<String> rules = new ArrayList<>();
        for (OptionField item : fields) {
            String rule = valueRule(item.schema());
            if (rule != null) rules.add(rule);
        }
        if (rules.size() != fields.size() || (!lark && !"text".equals(freeformType(freeform)))) return null;
        return new Custom(field, freeform, new Options(fields, describe(field, fields),
                lark ? lineGrammar(fields, rules, freeform) : null));
    }

    private static String freeformType(Map<String, Object> freeform) {
        return (String) freeform.get("type");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asStringMap(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    /**
     * Keys in any order, with spaces after `{`, `:` and `,` and before `}`. The tool's own schema checks the values it
     * gets, as it does for a JSON call. Without required parameters a call may leave the line out, so plain raw text
     * can't start with the prefix. A tool's own grammar becomes the body, its `start` renamed to `fb_start`.
     */
    private static String lineGrammar(List<OptionField> fields, List<String> rules, Map<String, Object> format) {
        boolean text = "text".equals(freeformType(format));
        String body = text ? "ff_body" : "fb_start";
        String plain = text ? "ff_plain" : body;
        boolean anyRequired = fields.stream().anyMatch(OptionField::required);
        List<String> lines = new ArrayList<>();
        lines.add("start: ff_line " + body + (anyRequired ? "" : " | " + plain));
        lines.add("ff_line: " + larkString(PREFIX) + " \" \"* \"{\" \" \"* ff_pair (\" \"* \",\" \" \"* ff_pair)* \" \"* \"}\" \"\\n\"");
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            pairs.add(larkString(jsonString(fields.get(i).name())) + " \" \"* \":\" \" \"* " + rules.get(i));
        }
        lines.add("ff_pair: " + String.join(" | ", pairs));
        if (text) {
            lines.add("ff_body: /[\\s\\S]+/");
            lines.add("ff_plain: /" + notStartingWith(PREFIX) + "/");
        } else if ("regex".equals(freeformType(format))) {
            lines.add("fb_start: /" + regexPattern(format).replaceAll("\\\\?/", "\\\\/") + "/");
        } else {
            lines.add(Pattern.compile("^([ \\t]*)start([ \\t]*:)", Pattern.MULTILINE)
                    .matcher(grammarText(format)).replaceFirst("$1fb_start$2"));
        }
        return String.join("\n", lines);
    }

    private static String valueRule(JsonNode schema) {
        JsonNode enumNode = schema.get("enum");
        if (enumNode != null && enumNode.isArray()) {
            if (enumNode.isEmpty()) return null;
            List<String> items = new ArrayList<>();
            for (JsonNode item : enumNode) items.add(larkString(encodeJson(item)));
            return "(" + String.join(" | ", items) + ")";
        }
        String type = typeOf(schema);
        if ("boolean".equals(type)) return "(\"true\" | \"false\")";
        if ("number".equals(type)) return "/-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/";
        if ("string".equals(type))
            return "/\"(?:[^\"\\\\\\x00-\\x1f]|\\\\[\"\\\\\\/bfnrt]|\\\\u[0-9a-fA-F]{4})*\"/";
        if (!"integer".equals(type)) return null;
        double lowest = minimum(schema);
        if (lowest >= 1) return "/[1-9][0-9]*/";
        return lowest >= 0 ? "/0|[1-9][0-9]*/" : "/-?(?:0|[1-9][0-9]*)/";
    }

    /** `type` when it is a single string, otherwise null (JS `schema.type === "..."` on a non-string is false). */
    private static String typeOf(JsonNode schema) {
        JsonNode type = schema.get("type");
        return type != null && type.isTextual() ? type.asText() : null;
    }

    private static double minimum(JsonNode schema) {
        double min = schema.get("minimum") != null && schema.get("minimum").isNumber()
                ? schema.get("minimum").asDouble() : Double.NEGATIVE_INFINITY;
        double exclusive = schema.get("exclusiveMinimum") != null && schema.get("exclusiveMinimum").isNumber()
                ? schema.get("exclusiveMinimum").asDouble() + 1 : Double.NEGATIVE_INFINITY;
        return Math.max(min, exclusive);
    }

    private static String describe(String field, List<OptionField> fields) {
        List<OptionField> required = fields.stream().filter(OptionField::required).toList();
        OptionField fallback = fields.stream().filter(item -> "boolean".equals(typeOf(item.schema()))).findFirst()
                .orElse(fields.get(0));
        List<OptionField> example = required.isEmpty() ? List.of(fallback) : required;
        List<String> lines = new ArrayList<>();
        lines.add(required.isEmpty()
                ? "To set the parameters below, start with a `" + PREFIX + "` line holding a JSON object of them, then write `"
                        + field + "` from the next line. Leave the line out to use the defaults."
                : "Start with a `" + PREFIX + "` line holding a JSON object of the parameters below, then write `" + field
                        + "` from the next line.");
        for (OptionField item : fields) {
            JsonNode enumNode = item.schema().get("enum");
            String kind;
            if (enumNode != null && enumNode.isArray()) {
                List<String> values = new ArrayList<>();
                for (JsonNode v : enumNode) values.add(encodeJson(v));
                kind = "one of " + String.join(", ", values);
            } else {
                kind = typeText(item.schema());
            }
            JsonNode description = item.schema().get("description");
            lines.add("- `" + item.name() + "` (" + kind + (item.required() ? ", required" : "") + ")"
                    + (description != null && description.isTextual() ? ": " + description.asText() : ""));
        }
        lines.add("For example:");
        List<String> pairs = new ArrayList<>();
        for (OptionField item : example) pairs.add(jsonString(item.name()) + ": " + sample(item.schema()));
        lines.add(PREFIX + " {" + String.join(", ", pairs) + "}");
        lines.add("<" + field + ">");
        return String.join("\n", lines);
    }

    /** JS `String(schema.type)`: a string as is, an array joined by commas, otherwise "undefined". */
    private static String typeText(JsonNode schema) {
        JsonNode type = schema.get("type");
        if (type == null) return "undefined";
        if (type.isTextual()) return type.asText();
        if (type.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode t : type) parts.add(t.isTextual() ? t.asText() : t.toString());
            return String.join(",", parts);
        }
        return type.toString();
    }

    private static String sample(JsonNode schema) {
        JsonNode enumNode = schema.get("enum");
        if (enumNode != null && enumNode.isArray()) return encodeJson(enumNode.get(0));
        if ("boolean".equals(typeOf(schema))) return "true";
        if ("string".equals(typeOf(schema))) return "\"...\"";
        return String.valueOf((long) Math.max(1, minimum(schema)));
    }

    /** A regex for text that does not start with `prefix`: it differs from the prefix at some character, or is a shorter prefix of it. */
    static String notStartingWith(String prefix) {
        List<String> chars = prefix.codePoints().mapToObj(Character::toString).toList();
        List<String> differs = new ArrayList<>();
        for (int i = 0; i < chars.size(); i++) differs.add(head(chars, i) + "[^" + escapeClass(chars.get(i)) + "]");
        List<String> shorter = new ArrayList<>();
        for (int i = 1; i < chars.size(); i++) shorter.add(head(chars, i));
        List<String> parts = new ArrayList<>();
        parts.add("(?:" + String.join("|", differs) + ")[\\s\\S]*");
        parts.addAll(shorter);
        return String.join("|", parts);
    }

    private static String head(List<String> chars, int end) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < end; i++) out.append(escapeRegex(chars.get(i)));
        return out.toString();
    }

    private static String escapeRegex(String ch) {
        return ch.replaceAll("[\\\\^$.*+?()\\[\\]{}|/]", "\\\\$0");
    }

    private static String escapeClass(String ch) {
        return ch.replaceAll("[\\\\\\]^\\-/]", "\\\\$0");
    }

    /** Custom tools in this request, including ones added mid-conversation, by flattened tool name. */
    public static Map<String, Custom> tools(LLMRequest request) {
        opencode.ai.schema.Options.Capabilities caps = OpenAIChat.capabilitiesOf(OpenAIChat.modelOf(request));
        List<String> formats = caps == null || caps.tools() == null || caps.tools().freeform() == null
                ? List.of() : caps.tools().freeform();
        List<ToolEntry> all = new ArrayList<>(request.tools());
        for (var message : request.messages()) {
            var changes = ToolUpdates.toolsUpdate(message);
            if (changes != null) all.addAll(changes.add());
        }
        Map<String, Custom> out = new LinkedHashMap<>();
        for (ToolDefinition tool : ToolUpdates.flattenTools(all)) {
            Custom custom = resolve(tool, formats);
            if (custom != null) out.put(tool.name(), custom);
        }
        return out;
    }

    /** The grammar to send, or null for unconstrained text. */
    public static Grammar grammar(Custom custom) {
        if (custom.options() != null) {
            return custom.options().grammar() == null ? null : new Grammar("lark", custom.options().grammar());
        }
        Map<String, Object> format = custom.format();
        if ("text".equals(freeformType(format))) return null;
        return new Grammar(freeformType(format), "regex".equals(freeformType(format)) ? regexPattern(format)
                : grammarText(format));
    }

    /** The custom tool's description, with how to write the line when the tool has other parameters. */
    public static String description(ToolDefinition tool, Custom custom) {
        return custom.options() != null ? tool.description() + "\n\n" + custom.options().description() : tool.description();
    }

    /**
     * Raw text replayed for a past call: its field after a line for the other parameters, or the whole input as JSON
     * when the field is not a string. The line the model wrote, saved as `header`, replays as is while it still says
     * the same, so the prompt cache holds; otherwise a fresh line is written.
     */
    public static String toRaw(Custom custom, Object input, String header) {
        Object value = Record.isRecord(input) ? asMap(input).get(custom.field()) : null;
        if (!(value instanceof String text) || !Record.isRecord(input)) return encodeJson(input == null ? Map.of() : input);
        List<OptionField> fields = custom.options() == null ? List.of() : custom.options().fields();
        String options = encodeJson(pick(fields, asMap(input)));
        if (options.equals("{}")) return text;
        Optional<Map<String, Object>> saved = header == null ? Optional.empty() : decodeLine(header);
        boolean same = saved.isPresent() && encodeJson(pick(fields, saved.get())).equals(options);
        return (same ? header : PREFIX + " " + options) + "\n" + text;
    }

    private static Map<String, Object> pick(List<OptionField> fields, Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (OptionField item : fields) {
            if (input.get(item.name()) != null) out.put(item.name(), input.get(item.name()));
        }
        return out;
    }

    /**
     * JSON arguments for a raw call, with its line as `header`. A call to an undeclared custom tool fills `input`. A
     * line that isn't a JSON object stays raw text, which fails as malformed JSON; the tool's schema checks the rest.
     */
    public static Parsed parse(Custom custom, String raw) {
        int end = raw.indexOf('\n');
        if (custom == null || custom.options() == null || !raw.startsWith(PREFIX) || end == -1)
            return new Parsed(encodeJson(Map.of(field(custom), raw)), null);
        String header = raw.substring(0, end);
        Optional<Map<String, Object>> options = decodeLine(header);
        if (options.isEmpty()) return new Parsed(raw, null);
        Map<String, Object> merged = new LinkedHashMap<>(options.get());
        merged.put(custom.field(), raw.substring(end + 1));
        return new Parsed(encodeJson(merged), header);
    }

    private static Optional<Map<String, Object>> decodeLine(String header) {
        return decodeArguments(header.substring(PREFIX.length()));
    }

    private static String field(Custom custom) {
        return custom == null ? "input" : custom.field();
    }

    /** The opening fragment, `{"field":"`, followed by the escaped first text. */
    public static String streamStart(Custom custom, String raw) {
        return "{" + jsonString(field(custom)) + ":\"" + streamDelta(raw);
    }

    public static String streamStart(Custom custom) {
        return streamStart(custom, "");
    }

    public static String streamDelta(String raw) {
        String json = jsonString(raw);
        return json.substring(1, json.length() - 1);
    }

    private static Optional<Map<String, Object>> decodeArguments(String json) {
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isObject()) return Optional.empty();
            return Optional.of(MAPPER.convertValue(node, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    /**
     * Close the JSON fragment of each open custom call, and set its input from the raw text. With a `final` raw input
     * that the streamed fragments don't decode to, the final one sets the input and the streamed one stays unclosed.
     * A line the model wrote goes in the call's provider metadata as `header`, so it replays exactly.
     */
    public static <K> Closed<K> close(Map<K, PendingTool> tools, Iterable<K> keys, Map<String, Custom> custom,
            String metadataKey, String finalInput) {
        Map<K, PendingTool> state = tools;
        List<StreamEvent> events = new ArrayList<>();
        for (K key : keys) {
            PendingTool pending = state.get(key);
            if (pending == null) continue;
            Custom definition = custom.get(pending.name());
            Object streamed = decodeArguments(pending.input() + STREAM_END)
                    .map(map -> map.get(field(definition))).orElse(null);
            if (finalInput != null && !finalInput.equals(streamed)) {
                state = with(state, key, settle(pending, definition, metadataKey, finalInput));
                continue;
            }
            ToolStream.AppendOutcome<K> appended = ToolStream.append(state, key, STREAM_END);
            if (appended == null) continue;
            state = appended.tools();
            events.addAll(appended.events());
            if (streamed instanceof String s) state = with(state, key, settle(appended.tool(), definition, metadataKey, s));
        }
        return new Closed<>(state, events);
    }

    private static <K> Map<K, PendingTool> with(Map<K, PendingTool> tools, K key, PendingTool tool) {
        Map<K, PendingTool> next = new LinkedHashMap<>(tools);
        next.put(key, tool);
        return next;
    }

    private static PendingTool settle(PendingTool tool, Custom custom, String metadataKey, String raw) {
        Parsed parsed = parse(custom, raw);
        if (parsed.header() == null) return new PendingTool(tool.id(), tool.name(), tool.namespace(), parsed.input(),
                tool.providerExecuted(), tool.native_());
        Map<String, Map<String, Object>> native_ = tool.native_() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(tool.native_());
        Map<String, Object> entry = new LinkedHashMap<>();
        Map<String, Object> existing = native_.get(metadataKey);
        if (existing != null) entry.putAll(existing);
        entry.put("header", parsed.header());
        native_.put(metadataKey, entry);
        return new PendingTool(tool.id(), tool.name(), tool.namespace(), parsed.input(), tool.providerExecuted(), native_);
    }

    /** Provider metadata marking a call that arrived as a custom tool call. */
    public static Map<String, Object> metadata(String itemId, boolean custom) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("itemId", itemId);
        if (custom) out.put("custom", true);
        return out;
    }

    /**
     * Whether a replayed call keeps its item id: only when it goes out as the type it arrived as, since OpenAI item
     * ids name their type (`fc_`, `ctc_`). The `call_id` always survives.
     */
    public static boolean keepsItemID(Map<String, Map<String, Object>> native_, String key, boolean custom) {
        Map<String, Object> entry = native_ == null ? null : native_.get(key);
        boolean isCustom = entry != null && Boolean.TRUE.equals(entry.get("custom"));
        return isCustom == custom;
    }

    // ----- string and JSON helpers (JS JSON.stringify semantics) -----

    /** JS `JSON.stringify(string)`: escapes quotes, backslashes and controls, and lone surrogates. */
    static String jsonString(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2).append('"');
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < n && Character.isLowSurrogate(s.charAt(i + 1))) {
                        out.append(c).append(s.charAt(i + 1));
                        i++;
                    } else if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** JS `JSON.stringify(value)` for the values this module encodes: strings, numbers, booleans, maps and lists. */
    static String encodeJson(Object value) {
        if (value == null) return "null";
        if (value instanceof String s) return jsonString(s);
        if (value instanceof JsonNode node) {
            if (node.isTextual()) return jsonString(node.asText());
            return node.toString();
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** `JSON.stringify(text)` wrapped as a Lark string literal. */
    private static String larkString(String text) {
        return jsonString(text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> m) return (Map<String, Object>) m;
        return MAPPER.convertValue(value, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
    }

    /** `format.pattern` of a regex freeform format. */
    private static String regexPattern(Map<String, Object> format) {
        return (String) format.get("pattern");
    }

    /** `format.grammar` of a lark freeform format. */
    private static String grammarText(Map<String, Object> format) {
        return (String) format.get("grammar");
    }
}
