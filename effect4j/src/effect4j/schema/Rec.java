package effect4j.schema;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Immutable insertion-ordered string-keyed map: the decoded form of Struct/Record/Class. */
public final class Rec extends AbstractMap<String, Object> {
    public static final Rec EMPTY = new Rec(Map.of());

    private final Map<String, Object> m;

    public Rec(Map<String, ?> src) {
        this.m = Collections.unmodifiableMap(new LinkedHashMap<>(src));
    }

    /** Rec.of("a", 1, "b", 2). */
    public static Rec of(Object... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("odd key/value count");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            out.put((String) kv[i], kv[i + 1]);
        }
        return new Rec(out);
    }

    @Override
    public Set<Entry<String, Object>> entrySet() {
        return m.entrySet();
    }

    @Override
    public Object get(Object key) {
        return m.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return m.containsKey(key);
    }

    @Override
    public int size() {
        return m.size();
    }

    public boolean has(String k) {
        return m.containsKey(k);
    }

    /** Value present and non-null. */
    public Optional<Object> opt(String k) {
        return Optional.ofNullable(m.get(k));
    }

    private Object req(String k) {
        if (!m.containsKey(k)) {
            throw new IllegalArgumentException("missing key \"" + k + "\"");
        }
        return m.get(k);
    }

    private <T> T typed(String k, Class<T> c) {
        Object v = req(k);
        if (!c.isInstance(v)) {
            throw new IllegalArgumentException("key \"" + k + "\" is " + Natives.show(v) + ", not " + c.getSimpleName());
        }
        return c.cast(v);
    }

    public String str(String k) {
        return typed(k, String.class);
    }

    public double num(String k) {
        return typed(k, Number.class).doubleValue();
    }

    public int intVal(String k) {
        return typed(k, Number.class).intValue();
    }

    public long longVal(String k) {
        return typed(k, Number.class).longValue();
    }

    public boolean bool(String k) {
        return typed(k, Boolean.class);
    }

    public Rec rec(String k) {
        Object v = req(k);
        if (v instanceof Rec r) {
            return r;
        }
        if (v instanceof Map<?, ?> mm) {
            Map<String, Object> c = new LinkedHashMap<>();
            mm.forEach((a, b) -> c.put(String.valueOf(a), b));
            return new Rec(c);
        }
        throw new IllegalArgumentException("key \"" + k + "\" is not an object");
    }

    public List<?> list(String k) {
        return typed(k, List.class);
    }

    public List<String> strings(String k) {
        List<String> out = new ArrayList<>();
        for (Object o : list(k)) {
            out.add((String) o);
        }
        return out;
    }

    public List<Rec> recs(String k) {
        List<Rec> out = new ArrayList<>();
        for (Object o : list(k)) {
            out.add(o instanceof Rec r ? r : new Rec(Natives.toMap(o)));
        }
        return out;
    }

    public Optional<String> optStr(String k) {
        return m.get(k) instanceof String s ? Optional.of(s) : Optional.empty();
    }

    public Optional<Double> optNum(String k) {
        return m.get(k) instanceof Number n ? Optional.of(n.doubleValue()) : Optional.empty();
    }

    public Optional<Boolean> optBool(String k) {
        return m.get(k) instanceof Boolean b ? Optional.of(b) : Optional.empty();
    }

    public Optional<Rec> optRec(String k) {
        return m.get(k) == null ? Optional.empty() : Optional.of(rec(k));
    }

    public String tag() {
        return str("_tag");
    }

    public Rec with(String k, Object v) {
        Map<String, Object> c = new LinkedHashMap<>(m);
        c.put(k, v);
        return new Rec(c);
    }

    public Rec without(String... ks) {
        Map<String, Object> c = new LinkedHashMap<>(m);
        for (String k : ks) {
            c.remove(k);
        }
        return new Rec(c);
    }

    public Rec merge(Map<String, ?> other) {
        Map<String, Object> c = new LinkedHashMap<>(m);
        c.putAll(other);
        return new Rec(c);
    }

    /** Map to a typed value, e.g. {@code rec.as(Foo::new)}. */
    public <B> B as(Function<Rec, B> fn) {
        return fn.apply(this);
    }

    public com.fasterxml.jackson.databind.JsonNode toJson() {
        return Natives.toJson(this);
    }
}
