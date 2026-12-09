package effect4j.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Schema;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Conversions between Jackson trees and plain Java values (Map/List/String/Number/Boolean/null). */
public final class Natives {
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Natives() {}

    /** JsonNode -> native; anything else unchanged. */
    public static Object norm(Object in) {
        return in instanceof JsonNode n ? fromJson(n) : in;
    }

    public static Object fromJson(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return null;
        }
        if (n.isTextual()) {
            return n.textValue();
        }
        if (n.isBoolean()) {
            return n.booleanValue();
        }
        if (n.isIntegralNumber()) {
            return n.canConvertToLong() ? (Object) n.longValue() : n.bigIntegerValue();
        }
        if (n.isNumber()) {
            return n.doubleValue();
        }
        if (n.isArray()) {
            List<Object> l = new ArrayList<>();
            n.forEach(x -> l.add(fromJson(x)));
            return l;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        n.fields().forEachRemaining(e -> m.put(e.getKey(), fromJson(e.getValue())));
        return m;
    }

    public static JsonNode toJson(Object v) {
        return MAPPER.valueToTree(deep(v));
    }

    /** Rec/Optional/Codec/records to plain maps so Jackson sees only JSON-able values. */
    private static Object deep(Object v) {
        if (v instanceof Optional<?> o) {
            return o.map(Natives::deep).orElse(null);
        }
        if (v instanceof effect4j.Option<?> o) {
            return o.isSome() ? deep(o.getOrNull()) : null;
        }
        if (v instanceof Map<?, ?> || v instanceof Schema.Codec || v instanceof Record) {
            Map<String, Object> out = new LinkedHashMap<>();
            toMap(v).forEach((k, x) -> out.put(k, deep(x)));
            return out;
        }
        if (v instanceof Iterable<?> it && !(v instanceof JsonNode)) {
            List<Object> out = new ArrayList<>();
            it.forEach(x -> out.add(deep(x)));
            return out;
        }
        return v;
    }

    /** View an object as a string-keyed map (Map, Codec, TaggedErr, Java record); null if not object-like. */
    public static Map<String, Object> toMap(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, x) -> out.put(String.valueOf(k), x));
            return out;
        }
        if (v instanceof Schema.Codec c) {
            return c.toRec();
        }
        if (v instanceof Record r) {
            return recordMap(r);
        }
        return null;
    }

    /** Reflect a Java record's components (no Codec dispatch). */
    public static Map<String, Object> recordMap(Record r) {
        {
            Map<String, Object> out = new LinkedHashMap<>();
            try {
                for (RecordComponent rc : r.getClass().getRecordComponents()) {
                    rc.getAccessor().setAccessible(true);
                    out.put(rc.getName(), rc.getAccessor().invoke(r));
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            return out;
        }
    }

    static String show(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (!(n instanceof Double || n instanceof Float) || Double.isNaN(d) || Double.isInfinite(d)) {
                return n instanceof Double || n instanceof Float ? (Double.isNaN(d) ? "NaN" : d > 0 ? "Infinity" : "-Infinity") : n.toString();
            }
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString((long) d) : n.toString();
        }
        if (v instanceof String || v instanceof Map || v instanceof Iterable || v instanceof Record || v instanceof Schema.Codec) {
            try {
                return MAPPER.writeValueAsString(deep(v));
            } catch (Exception e) {
                return String.valueOf(v);
            }
        }
        return String.valueOf(v);
    }
}
