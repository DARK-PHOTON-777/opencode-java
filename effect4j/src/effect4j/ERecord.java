package effect4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/// Effect `Record` module (named ERecord to avoid java.lang.Record).
public final class ERecord {
    private ERecord() {}

    public static <K, A, B> Map<K, B> map(Map<K, A> m, BiFunction<A, K, B> f) {
        Map<K, B> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(k, f.apply(v, k)));
        return out;
    }

    public static <K, A, B> Map<K, B> map(Map<K, A> m, Function<A, B> f) {
        return map(m, (v, k) -> f.apply(v));
    }

    public static <K, A> List<K> keys(Map<K, A> m) {
        return new ArrayList<>(m.keySet());
    }
}
