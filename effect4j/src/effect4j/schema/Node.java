package effect4j.schema;

import effect4j.Schema;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** The single Schema implementation. Public only so effect4j.Schema can build nodes; use the Schema facade. */
public final class Node<A> implements Schema<A> {

    /** Parse result: a value or an issue. */
    public record Res(Object value, Issue issue) {
        public boolean ok() {
            return issue == null;
        }

        public static Res ok(Object v) {
            return new Res(v, null);
        }

        public static Res err(Issue i) {
            return new Res(null, i);
        }
    }

    @FunctionalInterface
    public interface Fn {
        Res apply(Object v, ParseOptions o);
    }

    private record TaggedMeta(String key, Map<Object, Node<?>> cases) {}

    private String kind;
    private Fn dec;
    private Fn enc;
    private Supplier<String> expected;
    private Map<String, Object> ann = Map.of();
    private List<Check> checks = List.of();
    private Object meta;
    private boolean optionalKey;
    private Supplier<Object> decDefault;
    private Supplier<Object> ctorDefault;
    private String tagName;
    private TaggedMeta tagged;

    private Node(String kind, Fn dec, Fn enc, Supplier<String> expected, Object meta) {
        this.kind = kind;
        this.dec = dec;
        this.enc = enc;
        this.expected = expected;
        this.meta = meta;
    }

    private Node<A> copy() {
        Node<A> n = new Node<>(kind, dec, enc, expected, meta);
        n.ann = ann;
        n.checks = checks;
        n.optionalKey = optionalKey;
        n.decDefault = decDefault;
        n.ctorDefault = ctorDefault;
        n.tagName = tagName;
        n.tagged = tagged;
        return n;
    }

    @SuppressWarnings("unchecked")
    public static <A> Node<A> of(Schema<A> s) {
        return (Node<A>) s;
    }

    @SuppressWarnings("unchecked")
    private static <T> Node<T> cast(Node<?> n) {
        return (Node<T>) n;
    }

    // ---------------------------------------------------------------- core parse

    public Res parse(Object in, ParseOptions o) {
        Object v = Natives.norm(in);
        Res r = dec.apply(v, o);
        return r.ok() ? runChecks(r.value(), o) : r;
    }

    public Res unparse(Object v, ParseOptions o) {
        Res r = enc.apply(v, o);
        if (!r.ok()) {
            return r;
        }
        Res c = runChecks(v, o);
        return c.ok() ? r : c;
    }

    private Res runChecks(Object value, ParseOptions o) {
        if (checks.isEmpty()) {
            return Res.ok(value);
        }
        List<Issue> issues = new ArrayList<>();
        for (Check c : checks) {
            String msg = c.run().apply(value);
            if (msg != null) {
                issues.add(new Issue.InvalidValue(value, msg));
                if (!o.allErrors()) {
                    break;
                }
            }
        }
        return issues.isEmpty() ? Res.ok(value) : Res.err(Issue.combine(value, issues));
    }

    // ---------------------------------------------------------------- primitives

    private static <A> Node<A> prim(String kind, String expected, Predicate<Object> p) {
        Fn f = (v, o) -> p.test(v) ? Res.ok(v) : Res.err(new Issue.InvalidType(expected, v));
        return new Node<>(kind, f, f, () -> expected, null);
    }

    public static Node<String> string() {
        return prim("string", "string", v -> v instanceof String);
    }

    public static Node<Number> number() {
        return prim("number", "number", v -> v instanceof Number);
    }

    public static Node<Boolean> bool() {
        return prim("boolean", "boolean", v -> v instanceof Boolean);
    }

    public static Node<Object> nul() {
        return prim("null", "null", Objects::isNull);
    }

    public static Node<Object> unknown() {
        return prim("unknown", "unknown", v -> true);
    }

    public static Node<Object> any() {
        return prim("any", "any", v -> true);
    }

    public static Node<Object> never() {
        return prim("never", "never", v -> false);
    }

    public static Node<Object> json() {
        return prim("json", "JSON value", Node::isJson);
    }

    private static boolean isJson(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean) {
            return true;
        }
        if (v instanceof Number n) {
            return Double.isFinite(n.doubleValue());
        }
        if (v instanceof List<?> l) {
            return l.stream().allMatch(Node::isJson);
        }
        if (v instanceof Map<?, ?> m) {
            return m.keySet().stream().allMatch(k -> k instanceof String) && m.values().stream().allMatch(Node::isJson);
        }
        return false;
    }

    static boolean litEq(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return x.doubleValue() == y.doubleValue();
        }
        return Objects.equals(a, b);
    }

    public static <A> Node<A> literal(Object lit) {
        Fn f = (v, o) -> litEq(v, lit) ? Res.ok(lit) : Res.err(new Issue.InvalidType(Natives.show(lit), v));
        return new Node<>("literal", f, f, () -> Natives.show(lit), lit);
    }

    public static <A> Node<A> declare(Predicate<Object> guard, String expected) {
        return prim("declare", expected, guard);
    }

    public static Node<Object> defect() {
        Fn d = (v, o) -> {
            if (v instanceof Throwable) {
                return Res.ok(v);
            }
            if (v instanceof Map<?, ?> m && m.get("message") instanceof String s) {
                return Res.ok(new RuntimeException(s));
            }
            return v instanceof String s ? Res.ok(new RuntimeException(s)) : Res.ok(new RuntimeException(Natives.show(v)));
        };
        Fn e = (v, o) -> {
            if (v instanceof Throwable t) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", t.getClass().getSimpleName());
                m.put("message", String.valueOf(t.getMessage()));
                return Res.ok(m);
            }
            return Res.ok(v);
        };
        return new Node<>("defect", d, e, () -> "Defect", null);
    }

    // ---------------------------------------------------------------- composites

    private static String showFields(Map<String, Node<?>> fields) {
        StringBuilder sb = new StringBuilder("{ ");
        boolean first = true;
        for (var e : fields.entrySet()) {
            if (!first) {
                sb.append("; ");
            }
            first = false;
            sb.append("readonly ").append(Natives.show(e.getKey())).append(e.getValue().optionalKey ? "?" : "").append(": ").append(e.getValue().expected.get());
        }
        return sb.append(fields.isEmpty() ? "}" : " }").toString();
    }

    public static Node<Rec> struct(Map<String, Schema<?>> fields) {
        Map<String, Node<?>> fs = new LinkedHashMap<>();
        fields.forEach((k, s) -> fs.put(k, of(s)));
        Map<String, Node<?>> ro = Collections.unmodifiableMap(fs);
        Fn d = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(showFields(ro), in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            Issue bad = decodeFields(ro, m, o, out, true);
            return bad == null ? Res.ok(new Rec(out)) : Res.err(bad);
        };
        Fn e = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(showFields(ro), in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            Issue bad = encodeFields(ro, m, o, out, true);
            return bad == null ? Res.ok(out) : Res.err(bad);
        };
        return new Node<>("struct", d, e, () -> showFields(ro), ro);
    }

    private static Object unwrap(Object v) {
        if (v instanceof Optional<?> op) {
            return op.orElse(null);
        }
        if (v instanceof effect4j.Option<?> op) {
            return op.getOrNull();
        }
        return v;
    }

    private static Issue decodeFields(Map<String, Node<?>> fields, Map<String, Object> m, ParseOptions o, Map<String, Object> out, boolean excess) {
        List<Issue> issues = new ArrayList<>();
        for (var f : fields.entrySet()) {
            String k = f.getKey();
            Node<?> n = f.getValue();
            if (!m.containsKey(k)) {
                if (n.decDefault != null) {
                    Res r = n.parse(n.decDefault.get(), o);
                    if (r.ok()) {
                        out.put(k, r.value());
                        continue;
                    }
                    issues.add(Issue.at(k, r.issue()));
                } else if (!n.optionalKey) {
                    issues.add(Issue.at(k, new Issue.MissingKey()));
                } else {
                    continue;
                }
                if (!o.allErrors()) {
                    return issues.get(0);
                }
                continue;
            }
            Res r = n.parse(m.get(k), o);
            if (r.ok()) {
                out.put(k, r.value());
            } else {
                issues.add(Issue.at(k, r.issue()));
                if (!o.allErrors()) {
                    return issues.get(0);
                }
            }
        }
        if (excess && !"ignore".equals(o.excess())) {
            for (var e : m.entrySet()) {
                if (!fields.containsKey(e.getKey())) {
                    if ("preserve".equals(o.excess())) {
                        out.put(e.getKey(), e.getValue());
                    } else {
                        issues.add(Issue.at(e.getKey(), new Issue.UnexpectedKey(e.getValue())));
                    }
                }
            }
        }
        return issues.isEmpty() ? null : Issue.combine(m, issues);
    }

    private static Issue encodeFields(Map<String, Node<?>> fields, Map<String, Object> m, ParseOptions o, Map<String, Object> out, boolean excess) {
        List<Issue> issues = new ArrayList<>();
        for (var f : fields.entrySet()) {
            String k = f.getKey();
            Node<?> n = f.getValue();
            Object v = m.containsKey(k) ? unwrap(m.get(k)) : null;
            boolean present = m.containsKey(k) && !(v == null && (m.get(k) instanceof Optional || m.get(k) instanceof effect4j.Option));
            if (present && v == null && (n.optionalKey || n.decDefault != null) && !n.unparse(null, o).ok()) {
                present = false;
            }
            if (!present) {
                if (n.optionalKey || n.decDefault != null) {
                    continue;
                }
                issues.add(Issue.at(k, new Issue.MissingKey()));
            } else {
                Res r = n.unparse(v, o);
                if (r.ok()) {
                    out.put(k, r.value());
                    continue;
                }
                issues.add(Issue.at(k, r.issue()));
            }
            if (!o.allErrors()) {
                return issues.get(0);
            }
        }
        if (excess && "preserve".equals(o.excess())) {
            m.forEach((k, v) -> {
                if (!fields.containsKey(k)) {
                    out.put(k, v);
                }
            });
        }
        return issues.isEmpty() ? null : Issue.combine(m, issues);
    }

    public static Node<Rec> structWithRest(Schema<Rec> struct, List<Schema<?>> rests) {
        Node<Rec> base = of(struct);
        @SuppressWarnings("unchecked")
        Map<String, Node<?>> fields = (Map<String, Node<?>>) base.meta;
        List<Node<?>> recs = new ArrayList<>();
        rests.forEach(r -> recs.add(of(r)));
        Fn d = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(base.expected.get(), in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            Issue bad = decodeFields(fields, m, o, out, false);
            if (bad != null) {
                return Res.err(bad);
            }
            for (var e : m.entrySet()) {
                if (fields.containsKey(e.getKey())) {
                    continue;
                }
                for (Node<?> r : recs) {
                    @SuppressWarnings("unchecked")
                    Node<?>[] kv = (Node<?>[]) r.meta;
                    if (kv[0].parse(e.getKey(), o).ok()) {
                        Res vr = kv[1].parse(e.getValue(), o);
                        if (!vr.ok()) {
                            return Res.err(Issue.at(e.getKey(), vr.issue()));
                        }
                        out.put(e.getKey(), vr.value());
                        break;
                    }
                }
            }
            return Res.ok(new Rec(out));
        };
        Fn e = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(base.expected.get(), in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            Issue bad = encodeFields(fields, m, o, out, false);
            if (bad != null) {
                return Res.err(bad);
            }
            for (var en : m.entrySet()) {
                if (fields.containsKey(en.getKey())) {
                    continue;
                }
                for (Node<?> r : recs) {
                    Node<?>[] kv = (Node<?>[]) r.meta;
                    if (kv[0].parse(en.getKey(), o).ok()) {
                        Res vr = kv[1].unparse(en.getValue(), o);
                        if (!vr.ok()) {
                            return Res.err(Issue.at(en.getKey(), vr.issue()));
                        }
                        out.put(en.getKey(), vr.value());
                        break;
                    }
                }
            }
            return Res.ok(out);
        };
        Node<Rec> n = new Node<>("struct", d, e, base.expected, fields);
        n.ann = base.ann;
        return n;
    }

    public static Node<Rec> record(Schema<?> key, Schema<?> value) {
        Node<?> kn = of(key);
        Node<?> vn = of(value);
        String exp = "{ readonly [x: " + kn.expected.get() + "]: " + vn.expected.get() + " }";
        Fn d = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(exp, in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) {
                Res kr = kn.parse(e.getKey(), o);
                if (!kr.ok()) {
                    return Res.err(Issue.at(e.getKey(), kr.issue()));
                }
                Res vr = vn.parse(e.getValue(), o);
                if (!vr.ok()) {
                    return Res.err(Issue.at(e.getKey(), vr.issue()));
                }
                out.put(String.valueOf(kr.value()), vr.value());
            }
            return Res.ok(new Rec(out));
        };
        Fn e = (in, o) -> {
            Map<String, Object> m = Natives.toMap(in);
            if (m == null) {
                return Res.err(new Issue.InvalidType(exp, in));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            for (var en : m.entrySet()) {
                Res kr = kn.unparse(en.getKey(), o);
                if (!kr.ok()) {
                    return Res.err(Issue.at(en.getKey(), kr.issue()));
                }
                Res vr = vn.unparse(en.getValue(), o);
                if (!vr.ok()) {
                    return Res.err(Issue.at(en.getKey(), vr.issue()));
                }
                out.put(String.valueOf(kr.value()), vr.value());
            }
            return Res.ok(out);
        };
        return new Node<>("record", d, e, () -> exp, new Node<?>[] {kn, vn});
    }

    private static List<?> asList(Object in) {
        if (in instanceof List<?> l) {
            return l;
        }
        if (in instanceof Object[] a) {
            return java.util.Arrays.asList(a);
        }
        return null;
    }

    public static <A> Node<List<A>> array(Schema<A> element) {
        Node<?> en = of(element);
        String exp = "ReadonlyArray<" + en.expected.get() + ">";
        Fn d = (in, o) -> seq(in, o, exp, true, List.of(en), true);
        Fn e = (in, o) -> seq(in, o, exp, false, List.of(en), true);
        return new Node<>("array", d, e, () -> exp, en);
    }

    public static Node<List<Object>> tuple(List<Schema<?>> elements) {
        List<Node<?>> ns = new ArrayList<>();
        elements.forEach(s -> ns.add(of(s)));
        String exp = "readonly [" + String.join(", ", ns.stream().map(n -> n.expected.get()).toList()) + "]";
        Fn d = (in, o) -> seq(in, o, exp, true, ns, false);
        Fn e = (in, o) -> seq(in, o, exp, false, ns, false);
        return new Node<>("tuple", d, e, () -> exp, ns);
    }

    private static Res seq(Object in, ParseOptions o, String exp, boolean decode, List<Node<?>> els, boolean homogeneous) {
        List<?> l = asList(in);
        if (l == null) {
            return Res.err(new Issue.InvalidType(exp, in));
        }
        List<Issue> issues = new ArrayList<>();
        if (!homogeneous && l.size() != els.size()) {
            return Res.err(new Issue.InvalidType(exp, in));
        }
        List<Object> out = new ArrayList<>(l.size());
        for (int i = 0; i < l.size(); i++) {
            Node<?> n = homogeneous ? els.get(0) : els.get(i);
            Res r = decode ? n.parse(l.get(i), o) : n.unparse(l.get(i), o);
            if (r.ok()) {
                out.add(r.value());
            } else {
                issues.add(Issue.at(i, r.issue()));
                if (!o.allErrors()) {
                    return Res.err(issues.get(0));
                }
            }
        }
        return issues.isEmpty() ? Res.ok(Collections.unmodifiableList(out)) : Res.err(Issue.combine(in, issues));
    }

    public static Node<Object> union(List<Schema<?>> members) {
        List<Node<?>> ns = new ArrayList<>();
        members.forEach(s -> ns.add(of(s)));
        Supplier<String> exp = () -> ns.isEmpty() ? "never" : String.join(" | ", ns.stream().map(n -> n.expected.get()).toList());
        Fn d = (in, o) -> unionTry(in, o, exp.get(), ns, true);
        Fn e = (in, o) -> unionTry(in, o, exp.get(), ns, false);
        return new Node<>("union", d, e, exp, Collections.unmodifiableList(ns));
    }

    private static Res unionTry(Object in, ParseOptions o, String exp, List<Node<?>> ns, boolean decode) {
        List<Issue> issues = new ArrayList<>();
        for (Node<?> n : ns) {
            Res r = decode ? n.parse(in, o) : n.unparse(in, o);
            if (r.ok()) {
                return r;
            }
            issues.add(r.issue());
        }
        return Res.err(new Issue.AnyOf(exp, in, issues));
    }

    public static Node<Object> literals(List<?> values) {
        List<Schema<?>> ms = new ArrayList<>();
        values.forEach(v -> ms.add(literal(v)));
        Node<Object> n = union(ms);
        n.kind = "literals";
        return n;
    }

    public static <A> Node<A> suspend(Supplier<Schema<A>> thunk) {
        Supplier<Node<A>> memo = new Supplier<>() {
            Node<A> v;

            public synchronized Node<A> get() {
                if (v == null) {
                    v = of(thunk.get());
                }
                return v;
            }
        };
        return new Node<>("suspend", (v, o) -> memo.get().parse(v, o), (v, o) -> memo.get().unparse(v, o), () -> "<suspended>", null);
    }

    public static Node<String> fromJsonString(Schema<?> inner) {
        Node<?> n = of(inner);
        Fn d = (in, o) -> {
            if (!(in instanceof String s)) {
                return Res.err(new Issue.InvalidType("string", in));
            }
            Object parsed;
            try {
                parsed = Natives.fromJson(Natives.MAPPER.readTree(s));
            } catch (Exception ex) {
                return Res.err(new Issue.InvalidValue(in, "Invalid JSON string: " + ex.getMessage()));
            }
            return n.parse(parsed, o);
        };
        Fn e = (in, o) -> {
            Res r = n.unparse(in, o);
            if (!r.ok()) {
                return r;
            }
            try {
                return Res.ok(Natives.MAPPER.writeValueAsString(Natives.toJson(r.value())));
            } catch (Exception ex) {
                return Res.err(new Issue.InvalidValue(in, "Cannot stringify: " + ex.getMessage()));
            }
        };
        return new Node<>("fromJsonString", d, e, () -> "string", n);
    }

    // ---------------------------------------------------------------- tagged error / class

    public static Node<TaggedErr> taggedError(String tag, Map<String, Schema<?>> fields, Function<Rec, String> message) {
        Map<String, Schema<?>> all = new LinkedHashMap<>();
        all.put("_tag", tag(tag));
        all.putAll(fields);
        Node<Rec> st = struct(all);
        Fn d = (in, o) -> {
            Res r = st.parse(in instanceof TaggedErr t ? t.rec() : in, o);
            return r.ok() ? Res.ok(new TaggedErr(tag, (Rec) r.value(), message)) : r;
        };
        Fn e = (in, o) -> st.unparse(in instanceof TaggedErr t ? t.rec() : in, o);
        Node<TaggedErr> n = new Node<>("taggedError", d, e, st.expected, st.meta);
        n.tagName = tag;
        n.ann = Map.of("identifier", tag);
        return n;
    }

    public static <A> Node<A> tag(String tag) {
        Node<A> n = literal(tag);
        n.ctorDefault = () -> tag;
        return n;
    }

    // ---------------------------------------------------------------- Schema instance API

    @Override
    public Schema<A> annotate(Map<String, Object> annotations) {
        Node<A> n = copy();
        Map<String, Object> merged = new LinkedHashMap<>(ann);
        merged.putAll(annotations);
        n.ann = Collections.unmodifiableMap(merged);
        return n;
    }

    @Override
    public Map<String, Object> annotations() {
        return ann;
    }

    @Override
    public Schema<A> check(Check... cs) {
        Node<A> n = copy();
        List<Check> all = new ArrayList<>(checks);
        all.addAll(List.of(cs));
        n.checks = List.copyOf(all);
        return n;
    }

    @Override
    public Schema<A> refine(Predicate<A> p, Map<String, Object> annotations) {
        @SuppressWarnings("unchecked")
        Check c = Check.makeFilter(v -> p.test((A) v), annotations);
        return check(c);
    }

    @Override
    public Schema<A> branded(String brand) {
        List<Object> bs = new ArrayList<>(brands());
        bs.add(brand);
        return annotate(Map.of("brands", List.copyOf(bs)));
    }

    @Override
    public List<Object> brands() {
        return ann.get("brands") instanceof List<?> l ? new ArrayList<>(l) : new ArrayList<>();
    }

    @Override
    public <B> Schema<B> as(Function<A, B> fn) {
        Node<A> self = this;
        Node<B> n = new Node<>(kind, (v, o) -> {
            Res r = self.parse(v, o);
            @SuppressWarnings("unchecked")
            A a = (A) r.value();
            return r.ok() ? Res.ok(fn.apply(a)) : r;
        }, self::unparse, expected, meta);
        n.ann = ann;
        n.tagName = tagName;
        n.optionalKey = optionalKey;
        n.decDefault = decDefault;
        n.ctorDefault = ctorDefault;
        return n;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <B, I> Schema<B> transform(Schema<B> to, Function<A, I> decode, Function<I, A> encode) {
        Node<A> self = this;
        Node<B> t = of(to);
        Node<B> n = new Node<>("transform", (v, o) -> {
            Res r = self.parse(v, o);
            if (!r.ok()) {
                return r;
            }
            Object mapped;
            try {
                mapped = decode.apply((A) r.value());
            } catch (RuntimeException ex) {
                return Res.err(new Issue.InvalidValue(v, String.valueOf(ex.getMessage())));
            }
            return t.parse(mapped, o);
        }, (v, o) -> {
            Res r = t.unparse(v, o);
            if (!r.ok()) {
                return r;
            }
            Object mapped;
            try {
                mapped = encode.apply((I) r.value());
            } catch (RuntimeException ex) {
                return Res.err(new Issue.InvalidValue(v, String.valueOf(ex.getMessage())));
            }
            return self.unparse(mapped, o);
        }, self.expected, t.meta);
        n.optionalKey = self.optionalKey;
        n.decDefault = self.decDefault;
        n.ann = t.ann;
        return n;
    }

    /** Wrap decoding so failures are replaced by a fallback (None keeps the failure). */
    public Node<A> withCatch(Function<Issue, effect4j.Option<A>> fn) {
        Node<A> self = this;
        Node<A> n = copy();
        n.checks = List.of();
        n.dec = (v, o) -> {
            Res r = self.parse(v, o);
            if (r.ok()) {
                return r;
            }
            effect4j.Option<A> alt = fn.apply(r.issue());
            return alt.isSome() ? Res.ok(alt.getOrNull()) : r;
        };
        return n;
    }

    /** Type-side view: decodes by validating the already-decoded value. */
    public Node<A> toType() {
        Node<A> self = this;
        Fn f = (v, o) -> {
            Res r = self.unparse(v, o);
            return r.ok() ? Res.ok(v) : r;
        };
        Node<A> n = new Node<>(kind, f, f, expected, meta);
        n.ann = ann;
        n.optionalKey = optionalKey;
        n.tagName = tagName;
        n.tagged = tagged;
        return n;
    }

    /** Encoded-side view: validates that the value is decodable, passing it through. */
    public Node<Object> toEncoded() {
        Node<A> self = this;
        Fn f = (v, o) -> {
            Res r = self.parse(v, o);
            return r.ok() ? Res.ok(v) : r;
        };
        Node<Object> n = new Node<>(kind, f, f, expected, meta);
        n.ann = ann;
        n.optionalKey = optionalKey;
        return n;
    }

    @Override
    public Schema<A> optionalKey() {
        Node<A> n = copy();
        n.optionalKey = true;
        return n;
    }

    @Override
    public boolean isOptionalKey() {
        return optionalKey || decDefault != null;
    }

    @Override
    public Schema<A> withDecodingDefault(Supplier<Object> encodedDefault) {
        Node<A> n = copy();
        n.optionalKey = true;
        n.decDefault = encodedDefault;
        return n;
    }

    @Override
    public Schema<A> withConstructorDefault(Supplier<Object> value) {
        Node<A> n = copy();
        n.ctorDefault = value;
        return n;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Schema<?>> fields() {
        if (meta instanceof Map<?, ?> m && (kind.equals("struct") || kind.equals("taggedError"))) {
            return (Map<String, Schema<?>>) (Map<?, ?>) m;
        }
        throw new UnsupportedOperationException("fields() requires a struct schema (was " + kind + ")");
    }

    @Override
    public Schema<Rec> pick(String... keys) {
        Set<String> ks = new LinkedHashSet<>(List.of(keys));
        Map<String, Schema<?>> out = new LinkedHashMap<>();
        fields().forEach((k, v) -> {
            if (ks.contains(k)) {
                out.put(k, v);
            }
        });
        return struct(out);
    }

    @Override
    public Schema<Rec> omit(String... keys) {
        Set<String> ks = new LinkedHashSet<>(List.of(keys));
        Map<String, Schema<?>> out = new LinkedHashMap<>();
        fields().forEach((k, v) -> {
            if (!ks.contains(k)) {
                out.put(k, v);
            }
        });
        return struct(out);
    }

    @Override
    public Schema<Rec> extend(Map<String, Schema<?>> more) {
        Map<String, Schema<?>> out = new LinkedHashMap<>(fields());
        out.putAll(more);
        return struct(out);
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Schema<?>> members() {
        if (meta instanceof List<?> l && kind.equals("union") || kind.equals("literals")) {
            return (List<Schema<?>>) meta;
        }
        throw new UnsupportedOperationException("members() requires a union schema (was " + kind + ")");
    }

    @Override
    public List<Object> literals() {
        List<Object> out = new ArrayList<>();
        if (kind.equals("literal")) {
            out.add(meta);
        } else {
            for (Schema<?> m : members()) {
                out.add(of(m).meta);
            }
        }
        return out;
    }

    @Override
    public Schema<?> element() {
        if (kind.equals("array")) {
            return (Node<?>) meta;
        }
        throw new UnsupportedOperationException("element() requires an array schema");
    }

    @Override
    public Optional<String> tag() {
        return Optional.ofNullable(tagName);
    }

    @Override
    public Optional<Object> constructorDefault() {
        return Optional.ofNullable(ctorDefault).map(Supplier::get);
    }

    @Override
    @SuppressWarnings("unchecked")
    public A make(Map<String, ?> input) {
        Map<String, Object> m = new LinkedHashMap<>(input);
        if (meta instanceof Map<?, ?> fs && (kind.equals("struct") || kind.equals("taggedError"))) {
            ((Map<String, Node<?>>) fs).forEach((k, n) -> {
                if (!m.containsKey(k) && n.ctorDefault != null) {
                    m.put(k, n.ctorDefault.get());
                }
            });
            // Reorder so declared fields come first in declared order.
        }
        Res r = parse(m, ParseOptions.DEFAULT);
        if (!r.ok()) {
            throw new SchemaError(r.issue());
        }
        return (A) r.value();
    }

    // ---------------------------------------------------------------- tagged unions

    @Override
    public Schema<A> asTaggedUnion(String key) {
        Map<Object, Node<?>> cases = new LinkedHashMap<>();
        for (Schema<?> m : members()) {
            Node<?> mn = of(m);
            Node<?> f = mn.kind.equals("struct") || mn.kind.equals("taggedError") ? (Node<?>) mn.fields().get(key) : null;
            if (f == null) {
                throw new IllegalArgumentException("toTaggedUnion(\"" + key + "\"): member without a \"" + key + "\" field");
            }
            for (Object lit : f.literals()) {
                cases.put(lit, mn);
            }
        }
        Node<A> n = copy();
        n.tagged = new TaggedMeta(key, Collections.unmodifiableMap(cases));
        return n;
    }

    private TaggedMeta tm() {
        if (tagged == null) {
            throw new UnsupportedOperationException("not a tagged union; call toTaggedUnion(key) first");
        }
        return tagged;
    }

    @Override
    public Map<Object, Schema<?>> cases() {
        return Collections.unmodifiableMap(new LinkedHashMap<Object, Schema<?>>(tm().cases()));
    }

    @Override
    public Predicate<Object> guard(Object tag) {
        TaggedMeta t = tm();
        return v -> {
            Map<String, Object> m = Natives.toMap(v);
            return m != null && litEq(m.get(t.key()), tag);
        };
    }

    @Override
    public Predicate<Object> isAnyOf(Collection<?> tags) {
        List<Predicate<Object>> gs = tags.stream().map(this::guard).toList();
        return v -> gs.stream().anyMatch(g -> g.test(v));
    }

    @Override
    public <R> R match(Object value, Map<?, Function<Object, R>> handlers) {
        TaggedMeta t = tm();
        Map<String, Object> m = Natives.toMap(value);
        Object tag = m == null ? null : m.get(t.key());
        for (var e : handlers.entrySet()) {
            if (litEq(e.getKey(), tag)) {
                return e.getValue().apply(value);
            }
        }
        throw new IllegalArgumentException("no handler for " + t.key() + "=" + Natives.show(tag));
    }

    @Override
    public String expected() {
        return expected.get();
    }

    @Override
    public String toString() {
        return "Schema(" + expected.get() + ")";
    }

    // internal accessors for sibling classes
    String kind() {
        return kind;
    }
}
