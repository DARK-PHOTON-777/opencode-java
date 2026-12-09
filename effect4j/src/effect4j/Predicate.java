package effect4j;

import java.util.Map;

/// Effect `Predicate` refinements. TS `undefined`/`null` both map to Java null.
public final class Predicate {
    private Predicate() {}

    public static boolean isUndefined(Object o) { return o == null; }
    public static boolean isNotUndefined(Object o) { return o != null; }
    public static boolean isNull(Object o) { return o == null; }
    public static boolean isNotNull(Object o) { return o != null; }
    public static boolean isNullish(Object o) { return o == null; }
    public static boolean isNotNullish(Object o) { return o != null; }
    public static boolean isString(Object o) { return o instanceof String; }
    public static boolean isNumber(Object o) { return o instanceof Number; }
    public static boolean isBoolean(Object o) { return o instanceof Boolean; }
    public static boolean isFunction(Object o) { return o instanceof java.util.function.Function || o instanceof Runnable || o instanceof java.util.function.Supplier; }

    /// A non-null value that is not a primitive wrapper or string.
    public static boolean isObject(Object o) {
        return o != null && !(o instanceof CharSequence) && !(o instanceof Number) && !(o instanceof Boolean) && !(o instanceof Character);
    }

    /// Map key, or record component / public no-arg accessor / public field of that name.
    public static boolean hasProperty(Object o, String key) {
        if (!isObject(o)) return false;
        if (o instanceof Map<?, ?> m) return m.containsKey(key);
        Class<?> c = o.getClass();
        try {
            c.getMethod(key);
            return true;
        } catch (NoSuchMethodException e) {
            // fallthrough
        }
        try {
            c.getField(key);
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    /// `{_tag: tag}` — Tagged value or map with `_tag`.
    public static boolean isTagged(Object o, String tag) {
        if (o instanceof Tagged t) return tag.equals(t._tag());
        return o instanceof Map<?, ?> m && tag.equals(m.get("_tag"));
    }
}
