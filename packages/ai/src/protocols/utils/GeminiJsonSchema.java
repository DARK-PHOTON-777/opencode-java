package opencode.ai.protocols.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import opencode.ai.utils.Record;

/**
 * Port of protocols/utils/gemini-json-schema.ts ({@code export * as GeminiJsonSchema}).
 *
 * <p>Gemini's {@code parametersJsonSchema} accepts standard JSON Schema but rejects a few shapes that published tool
 * schemas commonly contain. Only those are rewritten; everything else is sent unchanged. JSON objects are
 * {@code Map<String, Object>} and arrays are {@code List<Object>}.
 */
public final class GeminiJsonSchema {
    private GeminiJsonSchema() {}

    public static final Set<String> SCHEMA_MAPS =
            Set.of("properties", "patternProperties", "$defs", "definitions", "dependentSchemas", "dependencies");
    public static final Set<String> VALUES = Set.of("const", "default", "enum", "examples", "dependentRequired");

    /** Object.fromEntries(Object.entries(record).map(...)), keeping key order. */
    public static Map<String, Object> mapValues(Map<String, Object> record, BiFunction<Object, String, Object> map) {
        var out = new LinkedHashMap<String, Object>();
        for (var entry : record.entrySet()) out.put(entry.getKey(), map.apply(entry.getValue(), entry.getKey()));
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    /** JS {@code Number(value)}: NaN for anything that is not numeric. */
    static double jsNumber(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        if (value instanceof Boolean b) return b ? 1 : 0;
        if (value == null) return 0;
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static Object normalizeNode(Object schema) {
        if (schema instanceof List<?> list) {
            var out = new ArrayList<Object>();
            for (Object item : list) out.add(normalizeNode(item));
            return out;
        }
        if (!Record.isRecord(schema)) return schema;
        Map<String, Object> s = asMap(schema);
        Object rawProperties = s.get("properties");
        Map<String, Object> properties = Record.isRecord(rawProperties) ? asMap(rawProperties) : null;
        var out = new LinkedHashMap<String, Object>();
        for (var entry : s.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (VALUES.contains(key)) {
                out.put(key, value);
            } else if (SCHEMA_MAPS.contains(key) && Record.isRecord(value)) {
                out.put(key, mapValues(asMap(value), (child, name) -> normalizeNode(child)));
            } else if (key.equals("required") && properties != null && value instanceof List<?> names) {
                // `required` may only name declared properties.
                var kept = new ArrayList<Object>();
                for (Object name : names)
                    if (name instanceof String n && properties.containsKey(n)) kept.add(n);
                out.put(key, kept);
            } else if (key.equals("exclusiveMinimum") && value instanceof Boolean b) {
                // Draft-04 boolean exclusive bounds become the numeric form.
                if (b && s.get("minimum") instanceof Number) out.put(key, s.get("minimum"));
            } else if (key.equals("exclusiveMaximum") && value instanceof Boolean b) {
                if (b && s.get("maximum") instanceof Number) out.put(key, s.get("maximum"));
            } else if (key.equals("minimum") && Boolean.TRUE.equals(s.get("exclusiveMinimum"))) {
                // dropped
            } else if (key.equals("maximum") && Boolean.TRUE.equals(s.get("exclusiveMaximum"))) {
                // dropped
            } else if (key.equals("items") && value instanceof List<?> tuple) {
                // Draft-07 tuples (`items` array plus `additionalItems`) are `prefixItems` plus `items` in 2020-12.
                out.put("prefixItems", normalizeNode(tuple));
            } else if (key.equals("additionalItems") && s.get("items") instanceof List<?>) {
                out.put("items", normalizeNode(value));
            } else {
                out.put(key, normalizeNode(value));
            }
        }
        return out;
    }

    /**
     * Gemini accepts a recursive {@code $ref} only when the loop passes through an optional property or potentially
     * empty array {@code items}. Other self-references are replaced with an unconstrained schema.
     */
    private static Object cutLoops(Object schema, String target, boolean safe) {
        if (schema instanceof List<?> list) {
            var out = new ArrayList<Object>();
            for (Object item : list) out.add(cutLoops(item, target, safe));
            return out;
        }
        if (!Record.isRecord(schema)) return schema;
        Map<String, Object> s = asMap(schema);
        if (Objects.equals(s.get("$ref"), target) && !safe) return new LinkedHashMap<String, Object>();
        Object rawRequired = s.get("required");
        List<?> required = rawRequired instanceof List<?> l ? l : List.of();
        return mapValues(s, (value, key) -> {
            if (VALUES.contains(key)) return value;
            if (key.equals("items"))
                return cutLoops(value, target, safe || !(jsNumber(s.get("minItems")) > 0));
            if (key.equals("properties") && Record.isRecord(value))
                return mapValues(asMap(value), (child, name) -> cutLoops(child, target, safe || !required.contains(name)));
            if (SCHEMA_MAPS.contains(key) && Record.isRecord(value))
                return mapValues(asMap(value), (child, name) -> cutLoops(child, target, safe));
            return cutLoops(value, target, safe);
        });
    }

    /** Rewrites a JSON Schema into the subset Gemini accepts; a non-object result becomes {@code {}}. */
    public static Map<String, Object> normalize(Map<String, Object> schema) {
        Object normalized = normalizeNode(schema);
        if (!Record.isRecord(normalized)) return new LinkedHashMap<>();
        Object result = cutLoops(
                mapValues(
                        asMap(normalized),
                        (value, key) -> (key.equals("$defs") || key.equals("definitions")) && Record.isRecord(value)
                                ? mapValues(
                                        asMap(value),
                                        (def, name) -> cutLoops(def, "#/" + key + "/" + name, false))
                                : value),
                "#",
                false);
        return Record.isRecord(result) ? asMap(result) : new LinkedHashMap<>();
    }
}
