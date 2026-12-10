package opencode.ai.utils;

// Port of ai/src/utils/sanitize.ts.

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.Media;
import opencode.ai.Secret;

public final class Sanitize {
    private Sanitize() {}

    private static final String REPLACEMENT = "�";

    /** JS `String.prototype.toWellFormed`: replace each lone UTF-16 surrogate with U+FFFD. */
    public static String toWellFormed(String value) {
        StringBuilder out = null;
        int n = value.length();
        for (int i = 0; i < n; i++) {
            char c = value.charAt(i);
            boolean lone;
            if (Character.isHighSurrogate(c)) {
                lone = !(i + 1 < n && Character.isLowSurrogate(value.charAt(i + 1)));
                if (!lone) {
                    if (out != null) out.append(c).append(value.charAt(i + 1));
                    i++;
                    continue;
                }
            } else {
                lone = Character.isLowSurrogate(c);
            }
            if (lone) {
                if (out == null) out = new StringBuilder(value.substring(0, i));
                out.append(REPLACEMENT);
            } else if (out != null) {
                out.append(c);
            }
        }
        return out == null ? value : out.toString();
    }

    /**
     * Replace lone UTF-16 surrogates in every string, key and nested value. Unchanged subtrees are returned by
     * reference so requests with large histories are not copied.
     */
    @SuppressWarnings("unchecked")
    public static <T> T sanitizeSurrogates(T value) {
        if (value == null) return null;
        if (value instanceof String s) return (T) toWellFormed(s);
        if (value instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            boolean same = true;
            for (Object item : list) {
                Object next = sanitizeSurrogates(item);
                items.add(next);
                if (next != item) same = false;
            }
            return same ? value : (T) items;
        }
        // Media assets carry binary or base64 payloads and a lazy byte cache, and a secret hides its value; flattening
        // either into a record would drop them.
        if (value instanceof byte[] || value instanceof Throwable || value instanceof Secret
                || value instanceof Media.Asset)
            return value;
        if (value instanceof Map<?, ?> map) {
            List<Object[]> entries = new ArrayList<>();
            boolean same = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                Object key = sanitizeSurrogates(e.getKey());
                Object entry = sanitizeSurrogates(e.getValue());
                entries.add(new Object[] {e.getKey(), key, e.getValue(), entry});
                if (key != e.getKey() || entry != e.getValue()) same = false;
            }
            if (same) return value;
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Object[] e : entries) out.put(e[1], e[3]);
            return (T) out;
        }
        // Java records stand in for Schema class instances: unchanged ones are kept; a changed one is copied into a
        // plain map, as upstream does for changed nodes.
        if (value.getClass().isRecord()) {
            RecordComponent[] components = value.getClass().getRecordComponents();
            Map<Object, Object> out = new LinkedHashMap<>();
            boolean same = true;
            for (RecordComponent c : components) {
                try {
                    Object original = c.getAccessor().invoke(value);
                    Object next = sanitizeSurrogates(original);
                    out.put(c.getName(), next);
                    if (next != original) same = false;
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException(ex);
                }
            }
            return same ? value : (T) out;
        }
        return value;
    }
}
