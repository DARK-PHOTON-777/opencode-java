package opencode.core.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Port of util/canonical-json.ts. Accepts Jackson JsonNode or plain Map/List/String/Number/Boolean/null. */
public final class CanonicalJson {
    private CanonicalJson() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static String canonicalJson(Object value) {
        if (value instanceof JsonNode node) {
            if (node.isArray()) {
                List<String> parts = new ArrayList<>();
                node.forEach(e -> parts.add(canonicalJson(e)));
                return "[" + String.join(",", parts) + "]";
            }
            if (node.isObject()) {
                List<String> keys = new ArrayList<>();
                node.fieldNames().forEachRemaining(keys::add);
                return object(keys.stream().collect(Collectors.toMap(k -> k, node::get, (a, b) -> b, java.util.LinkedHashMap::new)));
            }
            if (node.isNull() || node.isMissingNode()) return "null";
            if (node.isTextual()) return stringify(node.asText());
            if (node.isBoolean()) return String.valueOf(node.asBoolean());
            return number(node.numberValue());
        }
        if (value instanceof Collection<?> c) {
            return "[" + c.stream().map(CanonicalJson::canonicalJson).collect(Collectors.joining(",")) + "]";
        }
        if (value instanceof Object[] arr) return canonicalJson(java.util.Arrays.asList(arr));
        if (value instanceof Map<?, ?> m) return object(m);
        if (value == null) return "null";
        if (value instanceof CharSequence s) return stringify(s.toString());
        if (value instanceof Boolean b) return b.toString();
        if (value instanceof Number n) return number(n);
        return stringify(value.toString());
    }

    private static String object(Map<?, ?> m) {
        return "{"
                + m.entrySet().stream()
                        .map(e -> Map.entry(String.valueOf(e.getKey()), e.getValue()))
                        .sorted((a, b) -> a.getKey().compareTo(b.getKey()))
                        .map(e -> stringify(e.getKey()) + ":" + canonicalJson(e.getValue()))
                        .collect(Collectors.joining(","))
                + "}";
    }

    private static String number(Number n) {
        double d = n.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) return "null";
        if (n instanceof Double || n instanceof Float) {
            if (d == Math.rint(d) && Math.abs(d) < 1e21) return Long.toString((long) d);
            return java.math.BigDecimal.valueOf(d).stripTrailingZeros().toString().replace("E+", "e+").replace("E-", "e-");
        }
        return n.toString();
    }

    private static String stringify(String s) {
        try {
            return MAPPER.writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
