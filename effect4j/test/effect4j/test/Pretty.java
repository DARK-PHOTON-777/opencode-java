package effect4j.test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeType;
import effect4j.Option;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/// Normalization (value -> comparable tree), pretty-printing and line diff used by {@link Expect}.
final class Pretty {
    private Pretty() {}

    /// Property bag. `tag` is the record/bean class name (null for plain maps / JSON objects).
    record Obj(Class<?> tag, Map<Object, Object> map, Object orig) {}

    /// Normalized set (unordered).
    record SetN(Set<Object> items) {}

    // ------------------------------------------------------------------ normalize

    static Object norm(Object v, boolean strict) {
        return norm(v, strict, new IdentityHashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static Object norm(Object v, boolean strict, IdentityHashMap<Object, Boolean> seen) {
        if (v == null) return null;
        if (v instanceof Expect.Asym) return v;
        if (v instanceof Optional<?> o) return o.isPresent() ? norm(o.get(), strict, seen) : null;
        if (v instanceof Option<?> o) return o.isSome() ? norm(o.getOrNull(), strict, seen) : null;
        if (v instanceof JsonNode n) return fromJson(n);
        if (v instanceof CharSequence cs) return cs.toString();
        if (v instanceof Character c) return c.toString();
        if (v instanceof Number || v instanceof Boolean) return v;
        if (v instanceof Enum<?> e) return e.name();
        if (v instanceof Class<?>) return v;
        if (seen.put(v, true) != null) return "[Circular]";
        try {
            if (v instanceof Map<?, ?> m) {
                Map<Object, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    Object val = norm(e.getValue(), strict, seen);
                    if (val == null && !strict) continue;
                    out.put(String.valueOf(e.getKey()), val);
                }
                return new Obj(null, out, v);
            }
            if (v instanceof Set<?> s) {
                Set<Object> out = new LinkedHashSet<>();
                for (Object x : s) out.add(norm(x, strict, seen));
                return new SetN(out);
            }
            if (v instanceof Iterable<?> it && !(v instanceof Throwable)) {
                List<Object> out = new ArrayList<>();
                for (Object x : it) out.add(norm(x, strict, seen));
                return out;
            }
            if (v.getClass().isArray()) {
                List<Object> out = new ArrayList<>();
                int n = java.lang.reflect.Array.getLength(v);
                for (int i = 0; i < n; i++) out.add(norm(java.lang.reflect.Array.get(v, i), strict, seen));
                return out;
            }
            if (v instanceof Throwable t) {
                Map<Object, Object> m = new LinkedHashMap<>();
                m.put("name", t.getClass().getSimpleName());
                m.put("message", t.getMessage());
                return new Obj(t.getClass(), m, v);
            }
            if (v.getClass().isRecord()) {
                Map<Object, Object> out = new LinkedHashMap<>();
                for (RecordComponent rc : v.getClass().getRecordComponents()) {
                    Object val;
                    try {
                        var acc = rc.getAccessor();
                        acc.setAccessible(true);
                        val = acc.invoke(v);
                    } catch (ReflectiveOperationException e) {
                        val = "<inaccessible " + rc.getName() + ">";
                    }
                    val = norm(val, strict, seen);
                    if (val == null && !strict) continue;
                    out.put(rc.getName(), val);
                }
                return new Obj(v.getClass(), out, v);
            }
            return v; // opaque: compared with equals
        } finally {
            seen.remove(v);
        }
    }

    private static Object fromJson(JsonNode n) {
        JsonNodeType t = n.getNodeType();
        switch (t) {
            case NULL:
            case MISSING:
                return null;
            case BOOLEAN:
                return n.booleanValue();
            case NUMBER:
                return n.numberValue();
            case STRING:
                return n.textValue();
            case ARRAY: {
                List<Object> out = new ArrayList<>();
                for (JsonNode c : n) out.add(fromJson(c));
                return out;
            }
            case OBJECT: {
                Map<Object, Object> out = new LinkedHashMap<>();
                n.fields().forEachRemaining(e -> {
                    Object val = fromJson(e.getValue());
                    if (val != null) out.put(e.getKey(), val);
                });
                return new Obj(null, out, n);
            }
            default:
                return n.toString();
        }
    }

    // ------------------------------------------------------------------ numbers

    static int cmp(Number a, Number b) {
        if (a instanceof Double || a instanceof Float || b instanceof Double || b instanceof Float) {
            return Double.compare(a.doubleValue(), b.doubleValue());
        }
        return toBig(a).compareTo(toBig(b));
    }

    static BigDecimal toBig(Number n) {
        if (n instanceof BigDecimal d) return d;
        if (n instanceof java.math.BigInteger i) return new BigDecimal(i);
        if (n instanceof Double || n instanceof Float) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.valueOf(n.longValue());
    }

    // ------------------------------------------------------------------ equality

    static boolean eq(Object a, Object b, boolean strict) {
        if (a instanceof Expect.Asym x) return x.test(b);
        if (b instanceof Expect.Asym y) return y.test(a);
        if (a == null || b == null) return a == b;
        if (a instanceof Number x && b instanceof Number y) {
            if (isNaN(x) && isNaN(y)) return true;
            return cmp(x, y) == 0;
        }
        if (a instanceof Obj x && b instanceof Obj y) {
            if (strict && x.tag() != y.tag()) return false;
            if (x.map().size() != y.map().size()) return false;
            for (Map.Entry<Object, Object> e : x.map().entrySet()) {
                if (!y.map().containsKey(e.getKey())) return false;
                if (!eq(e.getValue(), y.map().get(e.getKey()), strict)) return false;
            }
            return true;
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) if (!eq(x.get(i), y.get(i), strict)) return false;
            return true;
        }
        if (a instanceof SetN x && b instanceof SetN y) {
            if (x.items().size() != y.items().size()) return false;
            outer:
            for (Object i : x.items()) {
                for (Object j : y.items()) if (eq(i, j, strict)) continue outer;
                return false;
            }
            return true;
        }
        if (a.getClass() != b.getClass() && (a instanceof Obj || b instanceof Obj || a instanceof List || b instanceof List
                || a instanceof SetN || b instanceof SetN)) return false;
        return a.equals(b);
    }

    static boolean isNaN(Number n) {
        return (n instanceof Double || n instanceof Float) && Double.isNaN(n.doubleValue());
    }

    /// toMatchObject semantics on normalized trees.
    static boolean subset(Object actual, Object expected) {
        if (expected instanceof Expect.Asym y) return y.test(actual);
        if (expected instanceof Obj e) {
            if (!(actual instanceof Obj a)) return false;
            for (Map.Entry<Object, Object> en : e.map().entrySet()) {
                Object av = a.map().get(en.getKey());
                if (!a.map().containsKey(en.getKey()) && en.getValue() != null) return false;
                if (!subset(av, en.getValue())) return false;
            }
            return true;
        }
        if (expected instanceof List<?> e) {
            if (!(actual instanceof List<?> a) || a.size() != e.size()) return false;
            for (int i = 0; i < e.size(); i++) if (!subset(a.get(i), e.get(i))) return false;
            return true;
        }
        return eq(actual, expected, false);
    }

    // ------------------------------------------------------------------ pretty

    static String fmt(Object raw) {
        return fmtNorm(norm(raw, true), 0, true);
    }

    static String fmtNorm(Object v, int depth, boolean multiline) {
        String ind = "  ".repeat(depth + 1);
        String end = "  ".repeat(depth);
        if (v == null) return "undefined";
        if (v instanceof String s) return quote(s);
        if (v instanceof Number n) return numStr(n);
        if (v instanceof Expect.Asym a) return a.toString();
        if (v instanceof Class<?> c) return "[class " + c.getSimpleName() + "]";
        if (v instanceof Obj o) {
            String head = o.tag() == null ? "" : o.tag().getSimpleName() + " ";
            if (o.map().isEmpty()) return head + "{}";
            StringBuilder sb = new StringBuilder(head).append("{\n");
            for (Map.Entry<Object, Object> e : o.map().entrySet()) {
                sb.append(ind).append(quote(String.valueOf(e.getKey()))).append(": ")
                        .append(fmtNorm(e.getValue(), depth + 1, multiline)).append(",\n");
            }
            return sb.append(end).append("}").toString();
        }
        if (v instanceof List<?> l) {
            if (l.isEmpty()) return "[]";
            StringBuilder sb = new StringBuilder("[\n");
            for (Object x : l) sb.append(ind).append(fmtNorm(x, depth + 1, multiline)).append(",\n");
            return sb.append(end).append("]").toString();
        }
        if (v instanceof SetN s) {
            if (s.items().isEmpty()) return "Set {}";
            StringBuilder sb = new StringBuilder("Set {\n");
            for (Object x : s.items()) sb.append(ind).append(fmtNorm(x, depth + 1, multiline)).append(",\n");
            return sb.append(end).append("}").toString();
        }
        return String.valueOf(v);
    }

    static String numStr(Number n) {
        if (n instanceof Double || n instanceof Float) {
            double d = n.doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        }
        return n.toString();
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                case '\r' -> sb.append("\\r");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /// Unified line diff (bun style): "- Expected" / "+ Received".
    static String diff(String expected, String received) {
        String[] a = expected.split("\n", -1);
        String[] b = received.split("\n", -1);
        int[][] lcs = new int[a.length + 1][b.length + 1];
        for (int i = a.length - 1; i >= 0; i--)
            for (int j = b.length - 1; j >= 0; j--)
                lcs[i][j] = a[i].equals(b[j]) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
        StringBuilder sb = new StringBuilder("- Expected\n+ Received\n\n");
        int i = 0, j = 0;
        while (i < a.length || j < b.length) {
            if (i < a.length && j < b.length && a[i].equals(b[j])) {
                sb.append("  ").append(a[i]).append('\n');
                i++;
                j++;
            } else if (j < b.length && (i >= a.length || lcs[i][j + 1] >= lcs[i + 1][j])) {
                sb.append("+ ").append(b[j++]).append('\n');
            } else {
                sb.append("- ").append(a[i++]).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    static List<Object> listOf(Object... xs) {
        return Arrays.asList(xs);
    }

    static boolean isCollectionLike(Object o) {
        return o instanceof Collection || (o != null && o.getClass().isArray());
    }
}
