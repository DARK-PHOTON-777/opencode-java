package opencode.ai.protocols.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import opencode.ai.utils.Record;

/**
 * Port of protocols/utils/tool-schema.ts. The upstream {@code ToolSchemaProjection} object is exposed as the static
 * members {@link #gemini}, {@link #moonshot} and {@link #tools}.
 *
 * <p>Schemas are JSON values: objects are {@code Map<String, Object>}, arrays are {@code List<Object>}. The tools
 * step takes the per-tool projection as a function: upstream builds it from {@code LLMRequest} tool entries, which
 * live in the schema package.
 */
public final class ToolSchema {
    private ToolSchema() {}

    /** Gemini's rules, applied to a whole schema. */
    public static Map<String, Object> gemini(Map<String, Object> schema) {
        return GeminiJsonSchema.normalize(schema);
    }

    // Moonshot rejects an `enum` without a sibling `type`. Its `type` may be one type, or one type plus "null".
    private static Object enumType(List<?> values) {
        var types = new LinkedHashSet<String>();
        for (Object value : values) types.add(jsType(value));
        if (types.size() == 1) return types.iterator().next();
        if (types.size() == 2 && types.contains("null")) {
            var out = new ArrayList<Object>();
            for (String type : types) if (!type.equals("null")) out.add(type);
            out.add("null");
            return out;
        }
        return null;
    }

    /** The JS {@code typeof} view of an enum value, with {@code null} and arrays named apart. */
    private static String jsType(Object value) {
        if (value == null) return "null";
        if (value instanceof List<?>) return "array";
        if (value instanceof String) return "string";
        if (value instanceof Number) return "number";
        if (value instanceof Boolean) return "boolean";
        return "object";
    }

    private static Object tupleItemsSchema(List<?> items) {
        var projected = new ArrayList<Object>();
        for (Object item : items) projected.add(moonshotNode(item));
        if (projected.isEmpty()) return new LinkedHashMap<String, Object>();
        if (projected.size() == 1) return projected.get(0);
        var anyOf = new LinkedHashMap<String, Object>();
        anyOf.put("anyOf", projected);
        return anyOf;
    }

    @SuppressWarnings("unchecked")
    private static Object moonshotNode(Object schema) {
        if (schema instanceof List<?> list) {
            var out = new ArrayList<Object>();
            for (Object item : list) out.add(moonshotNode(item));
            return out;
        }
        if (!Record.isRecord(schema)) return schema;
        Map<String, Object> s = (Map<String, Object>) schema;
        if (s.get("$ref") instanceof String ref) {
            var out = new LinkedHashMap<String, Object>();
            out.put("$ref", ref);
            return out;
        }
        Object type = s.get("type") == null && s.get("enum") instanceof List<?> values ? enumType(values) : null;
        var out = new LinkedHashMap<String, Object>();
        if (type != null) out.put("type", type);
        for (var entry : s.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (GeminiJsonSchema.VALUES.contains(key)) {
                out.put(key, value);
            } else if (GeminiJsonSchema.SCHEMA_MAPS.contains(key) && Record.isRecord(value)) {
                out.put(key, GeminiJsonSchema.mapValues((Map<String, Object>) value, (child, name) -> moonshotNode(child)));
            } else if (key.equals("items") && s.get("prefixItems") instanceof List<?>) {
                // dropped: prefixItems carries the tuple
            } else if (key.equals("items") && value instanceof List<?> tuple) {
                out.put(key, tupleItemsSchema(tuple));
            } else if (key.equals("prefixItems")) {
                if (!(value instanceof List<?> prefix)) {
                    if (!s.containsKey("items")) out.put("items", new LinkedHashMap<String, Object>());
                    continue;
                }
                var rest = new ArrayList<Object>();
                if (Record.isRecord(s.get("items"))) rest.add(s.get("items"));
                else if (s.get("items") instanceof List<?> items) rest.addAll(items);
                var all = new ArrayList<Object>(prefix);
                all.addAll(rest);
                out.put("items", tupleItemsSchema(all));
            } else if (key.equals("unevaluatedItems")) {
                // dropped
            } else {
                out.put(key, moonshotNode(value));
            }
        }
        return out;
    }

    /** Moonshot's rules, applied to a whole schema. */
    public static Map<String, Object> moonshot(Map<String, Object> schema) {
        Object projected = moonshotNode(schema);
        return Record.isRecord(projected) ? castMap(projected) : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    // An empty input struct is `{ not: { type: "null" } }`, and `anyOf` object branches from older releases. Both are
    // dropped so the root is a plain object schema.
    private static Map<String, Object> objectRoot(Map<String, Object> schema) {
        if ((schema.get("type") == null || "object".equals(schema.get("type")))
                && schema.get("not") instanceof Map<?, ?> not
                && "null".equals(not.get("type"))
                && not.size() == 1) {
            return withType(schema, "not");
        }
        if (schema.get("type") != null) return schema;
        if (schema.get("anyOf") instanceof List<?> anyOf
                && anyOf.stream().anyMatch(branch -> branch instanceof Map<?, ?> b
                        && "object".equals(b.get("type"))
                        && b.size() == 1)) {
            return withType(schema, "anyOf");
        }
        return withType(schema, null);
    }

    /** {@code { type: "object", ...schema }} without the marker key, when one is given. */
    private static Map<String, Object> withType(Map<String, Object> schema, String drop) {
        var out = new LinkedHashMap<String, Object>();
        out.put("type", "object");
        for (var entry : schema.entrySet()) if (!entry.getKey().equals(drop)) out.put(entry.getKey(), entry.getValue());
        return out;
    }

    /**
     * Applies the sanitizer a model selects. {@code sanitizer} is the model's explicit compatibility, else the
     * protocol default, else the family found from the model name (already resolved by the caller); null or
     * "none" leaves the object root unchanged.
     */
    public static Map<String, Object> modelCompatibility(Map<String, Object> schema, String sanitizer) {
        Map<String, Object> root = objectRoot(schema);
        if (sanitizer == null) return root;
        return switch (sanitizer) {
            case "gemini" -> gemini(root);
            case "moonshot" -> moonshot(root);
            default -> root;
        };
    }

    /**
     * Tool entries with each function tool's input schema projected. Namespaces recurse. {@code projectInput} is the
     * per-model projection (see {@link #modelCompatibility}).
     */
    public static List<Map<String, Object>> tools(
            List<Map<String, Object>> entries, Function<Map<String, Object>, Map<String, Object>> projectInput) {
        var out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> entry : entries) {
            var next = new LinkedHashMap<>(entry);
            if ("tool".equals(entry.get("type"))) {
                next.put("inputSchema", projectInput.apply(castMap(entry.get("inputSchema"))));
            } else {
                next.put("tools", tools(castList(entry.get("tools")), projectInput));
            }
            out.add(next);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object value) {
        return (List<Map<String, Object>>) value;
    }
}
