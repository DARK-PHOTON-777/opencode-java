package effect4j;

import java.lang.reflect.Array;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// Effect `Equal`: structural equality (arrays/lists/maps deeply; otherwise Object.equals).
public final class Equal {
    private Equal() {}

    public static boolean equals(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.getClass().isArray() && b.getClass().isArray()) {
            int n = Array.getLength(a);
            if (n != Array.getLength(b)) return false;
            for (int i = 0; i < n; i++) if (!equals(Array.get(a, i), Array.get(b, i))) return false;
            return true;
        }
        if (a instanceof List<?> la && b instanceof List<?> lb) {
            if (la.size() != lb.size()) return false;
            Iterator<?> ib = lb.iterator();
            for (Object x : la) if (!equals(x, ib.next())) return false;
            return true;
        }
        if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
            if (ma.size() != mb.size()) return false;
            for (Map.Entry<?, ?> e : ma.entrySet()) {
                if (!mb.containsKey(e.getKey()) || !equals(e.getValue(), mb.get(e.getKey()))) return false;
            }
            return true;
        }
        if (a instanceof Number na && b instanceof Number nb && !a.getClass().equals(b.getClass())) {
            return na.doubleValue() == nb.doubleValue();
        }
        return Objects.equals(a, b);
    }
}
