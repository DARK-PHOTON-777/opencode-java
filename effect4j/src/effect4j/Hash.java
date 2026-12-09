package effect4j;

import java.lang.reflect.Array;
import java.util.List;
import java.util.Map;

/// Effect `Hash`: structural hashing consistent with Equal.equals.
public final class Hash {
    private Hash() {}

    public static int hash(Object o) {
        if (o == null) return 0;
        if (o.getClass().isArray()) return array(o);
        if (o instanceof List<?> l) {
            int h = 6151;
            for (Object x : l) h = combine(h, hash(x));
            return optimize(h);
        }
        if (o instanceof Map<?, ?> m) {
            int h = 0; // order independent
            for (Map.Entry<?, ?> e : m.entrySet()) h += combine(hash(e.getKey()), hash(e.getValue()));
            return optimize(h);
        }
        if (o instanceof Number n) return number(n.doubleValue());
        return optimize(o.hashCode());
    }

    public static int string(String s) {
        int h = 5381;
        for (int i = 0; i < s.length(); i++) h = (h * 33) ^ s.charAt(i);
        return optimize(h);
    }

    public static int number(double n) {
        if (n != n || Double.isInfinite(n)) return 0;
        if (n == Math.rint(n) && Math.abs(n) < Integer.MAX_VALUE) return optimize((int) n);
        long bits = Double.doubleToLongBits(n);
        return optimize((int) (bits ^ (bits >>> 32)));
    }

    public static int combine(int a, int b) {
        return (a * 53) ^ b;
    }

    public static int array(Object arr) {
        int n = Array.getLength(arr);
        int h = 6151;
        for (int i = 0; i < n; i++) h = combine(h, hash(Array.get(arr, i)));
        return optimize(h);
    }

    public static int structure(Map<String, ?> m) {
        return hash(m);
    }

    /// Clears the top bits (mirrors Effect's 31-bit small-int optimisation).
    public static int optimize(int n) {
        return (n & 0xbfffffff) | ((n >>> 1) & 0x40000000);
    }
}
