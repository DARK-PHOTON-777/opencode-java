package effect4j.test;

import com.fasterxml.jackson.databind.JsonNode;
import effect4j.Effect;
import effect4j.Exit;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/// bun:test `expect` for Java. `import static effect4j.test.Expect.*;` then `expect(x).toBe(y)`.
/// `.not` is a public field; `.resolves()` / `.rejects()` are methods (Java has no property getters).
/// null, Optional.empty() and Option.none() all count as JS `undefined`/`null` for the nullish matchers, and
/// null-valued map entries / record components are treated as absent by toEqual / toMatchObject / toHaveProperty.
public final class Expect {
    private Expect() {}

    /// A block that may throw: `expect(() -> parse(x)).toThrow("bad")`.
    @FunctionalInterface
    public interface Thunk {
        void run() throws Throwable;
    }

    /// Thrown on a failed expectation (bun prints these as "error: expect(received)...").
    public static final class ExpectError extends AssertionError {
        public ExpectError(String msg) {
            super(msg);
        }
    }

    public static Matcher expect(Object actual) {
        return Matcher.create(actual);
    }

    public static Matcher expect(Thunk actual) {
        return Matcher.create(actual);
    }

    // ------------------------------------------------------------------ asymmetric matchers

    public abstract static class Asym {
        abstract boolean test(Object normalizedActual);

        abstract String describe();

        @Override
        public String toString() {
            return describe();
        }
    }

    /// `expect.not.*` namespace.
    public static final class Not {
        private Not() {}

        private static Asym negate(Asym a) {
            return new Asym() {
                boolean test(Object v) {
                    return !a.test(v);
                }

                String describe() {
                    return "Not" + a.describe();
                }
            };
        }

        public Asym arrayContaining(Object... items) {
            return negate(Expect.arrayContaining(items));
        }

        public Asym objectContaining(Object pattern) {
            return negate(Expect.objectContaining(pattern));
        }

        public Asym stringContaining(String s) {
            return negate(Expect.stringContaining(s));
        }

        public Asym stringMatching(String re) {
            return negate(Expect.stringMatching(re));
        }
    }

    public static final Not not = new Not();

    private static Object unwrapOrig(Object normalized) {
        return normalized instanceof Pretty.Obj o ? o.orig() : normalized;
    }

    public static Asym anything() {
        return new Asym() {
            boolean test(Object v) {
                return v != null;
            }

            String describe() {
                return "Anything";
            }
        };
    }

    public static Asym any(Class<?> cls) {
        return new Asym() {
            boolean test(Object v) {
                Object o = unwrapOrig(v);
                if (o == null) return false;
                if (Number.class.isAssignableFrom(wrap(cls))) return o instanceof Number;
                if (cls == Object.class) return true;
                if (cls == String.class || cls == CharSequence.class) return o instanceof CharSequence;
                if (cls == List.class || cls == Collection.class || cls == Iterable.class) return o instanceof Iterable;
                if (cls == Map.class) return o instanceof Map || o instanceof Pretty.Obj;
                return wrap(cls).isInstance(o);
            }

            String describe() {
                return "Any<" + cls.getSimpleName() + ">";
            }
        };
    }

    private static Class<?> wrap(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == boolean.class) return Boolean.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        return Character.class;
    }

    public static Asym objectContaining(Object pattern) {
        Object p = Pretty.norm(pattern, false);
        return new Asym() {
            boolean test(Object v) {
                return v instanceof Pretty.Obj && Pretty.subset(v, p);
            }

            String describe() {
                return "ObjectContaining " + Pretty.fmtNorm(p, 0, true);
            }
        };
    }

    public static Asym arrayContaining(Object... items) {
        List<Object> ps = new ArrayList<>();
        for (Object i : items) ps.add(Pretty.norm(i, false));
        return new Asym() {
            boolean test(Object v) {
                if (!(v instanceof List<?> l)) return false;
                outer:
                for (Object p : ps) {
                    for (Object x : l) if (Pretty.eq(x, p, false)) continue outer;
                    return false;
                }
                return true;
            }

            String describe() {
                return "ArrayContaining " + Pretty.fmtNorm(ps, 0, true);
            }
        };
    }

    public static Asym stringContaining(String s) {
        return new Asym() {
            boolean test(Object v) {
                return v instanceof String x && x.contains(s);
            }

            String describe() {
                return "StringContaining " + Pretty.quote(s);
            }
        };
    }

    public static Asym stringMatching(String re) {
        return stringMatching(Pattern.compile(re));
    }

    public static Asym stringMatching(Pattern re) {
        return new Asym() {
            boolean test(Object v) {
                return v instanceof String x && re.matcher(x).find();
            }

            String describe() {
                return "StringMatching " + re.pattern();
            }
        };
    }

    public static Asym closeTo(double n) {
        return closeTo(n, 2);
    }

    public static Asym closeTo(double n, int digits) {
        return new Asym() {
            boolean test(Object v) {
                return v instanceof Number x && Math.abs(x.doubleValue() - n) < Math.pow(10, -digits) / 2;
            }

            String describe() {
                return "NumberCloseTo " + n + " (" + digits + " digits)";
            }
        };
    }

    // ------------------------------------------------------------------ the matcher

    public static final class Matcher {
        private final Object actual;
        private final boolean neg;
        /// Negated view: `expect(x).not.toBe(y)`.
        public Matcher not;
        private String chain = "";

        private Matcher(Object actual, boolean neg) {
            this.actual = actual;
            this.neg = neg;
        }

        static Matcher create(Object actual) {
            Matcher a = new Matcher(actual, false);
            Matcher n = new Matcher(actual, true);
            a.not = n;
            n.not = a;
            return a;
        }

        private Matcher with(Object newActual, String prefix) {
            Matcher m = create(newActual);
            m.chain = prefix;
            m.not.chain = prefix;
            return m;
        }

        private String head(String name, String arg) {
            return "expect(received)." + chain + (neg ? "not." : "") + name + "(" + arg + ")";
        }

        private void check(boolean pass, String name, String arg, String detail) {
            if (pass == neg) throw new ExpectError(head(name, arg) + "\n\n" + detail);
        }

        private void checkDiff(boolean pass, String name, Object expected, Object received, boolean strict) {
            if (pass != neg) return;
            String e = Pretty.fmtNorm(Pretty.norm(expected, strict), 0, true);
            String r = Pretty.fmtNorm(Pretty.norm(received, strict), 0, true);
            String detail = neg
                    ? "Expected: not " + e
                    : (e.contains("\n") || r.contains("\n")
                            ? Pretty.diff(e, r)
                            : "Expected: " + e + "\nReceived: " + r);
            throw new ExpectError(head(name, "expected") + "\n\n" + detail);
        }

        private void checkSimple(boolean pass, String name, Object expected, Object received) {
            String e = Pretty.fmt(expected);
            String r = Pretty.fmt(received);
            check(pass, name, e, (neg ? "Expected: not " + e : "Expected: " + e) + "\nReceived: " + r);
        }

        // ---------------- resolves / rejects

        /// Awaits an Effect / CompletableFuture / Future / Thunk-less value and matches against the success value.
        public Matcher resolves() {
            Object v;
            try {
                v = T.await(actual);
            } catch (Throwable t) {
                throw new ExpectError("expect(received).resolves." + "\n\nExpected promise to resolve, but it rejected with: "
                        + Pretty.fmt(T.errorValue(t)));
            }
            return with(v, "resolves.");
        }

        /// Awaits and matches against the rejection value (typed failure, or the thrown exception).
        public Matcher rejects() {
            Object v;
            try {
                if (actual instanceof Thunk th) th.run();
                else T.await(actual);
            } catch (Throwable t) {
                return with(T.errorValue(t), "rejects.");
            }
            throw new ExpectError("expect(received).rejects.\n\nExpected promise to reject, but it resolved");
        }

        // ---------------- equality

        public void toBe(Object expected) {
            boolean pass;
            Object a = actual;
            if (a instanceof Number x && expected instanceof Number y) pass = Pretty.eq(x, y, true);
            else if (a instanceof CharSequence x && expected instanceof CharSequence y) pass = x.toString().equals(y.toString());
            else if (a instanceof Enum<?> || a instanceof Boolean || a instanceof Character || a instanceof Class) pass = a.equals(expected);
            else if (a instanceof Optional<?> o && o.isEmpty()) pass = expected instanceof Optional<?> p && p.isEmpty();
            else pass = a == expected;
            checkSimple(pass, "toBe", expected, a);
        }

        public void toEqual(Object expected) {
            checkDiff(Pretty.eq(Pretty.norm(actual, false), Pretty.norm(expected, false), false), "toEqual", expected, actual, false);
        }

        public void toStrictEqual(Object expected) {
            checkDiff(Pretty.eq(Pretty.norm(actual, true), Pretty.norm(expected, true), true), "toStrictEqual", expected, actual, true);
        }

        public void toMatchObject(Object expected) {
            Object a = Pretty.norm(actual, false);
            Object e = Pretty.norm(expected, false);
            checkDiff(Pretty.subset(a, e), "toMatchObject", expected, actual, false);
        }

        // ---------------- nullish / boolean

        private static boolean undef(Object o) {
            return Pretty.norm(o, false) == null;
        }

        public void toBeDefined() {
            check(!undef(actual), "toBeDefined", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeUndefined() {
            check(undef(actual), "toBeUndefined", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeNull() {
            check(undef(actual), "toBeNull", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeNullish() {
            toBeNull();
        }

        public void toBeTruthy() {
            check(truthy(actual), "toBeTruthy", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeFalsy() {
            check(!truthy(actual), "toBeFalsy", "", "Received: " + Pretty.fmt(actual));
        }

        private static boolean truthy(Object o) {
            Object n = Pretty.norm(o, false);
            if (n == null) return false;
            if (n instanceof Boolean b) return b;
            if (n instanceof Number x) return x.doubleValue() != 0 && !Double.isNaN(x.doubleValue());
            if (n instanceof String s) return !s.isEmpty();
            return true;
        }

        public void toBeTrue() {
            check(Boolean.TRUE.equals(actual), "toBeTrue", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeFalse() {
            check(Boolean.FALSE.equals(actual), "toBeFalse", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeNaN() {
            check(actual instanceof Number n && Pretty.isNaN(n), "toBeNaN", "", "Received: " + Pretty.fmt(actual));
        }

        // ---------------- numbers

        private int num(Object expected, String name) {
            if (!(actual instanceof Number a) || !(expected instanceof Number e)) {
                throw new ExpectError(head(name, Pretty.fmt(expected)) + "\n\nExpected numbers, received: " + Pretty.fmt(actual));
            }
            return Pretty.cmp(a, e);
        }

        public void toBeGreaterThan(Number n) {
            checkSimple(num(n, "toBeGreaterThan") > 0, "toBeGreaterThan", n, actual);
        }

        public void toBeGreaterThanOrEqual(Number n) {
            checkSimple(num(n, "toBeGreaterThanOrEqual") >= 0, "toBeGreaterThanOrEqual", n, actual);
        }

        public void toBeLessThan(Number n) {
            checkSimple(num(n, "toBeLessThan") < 0, "toBeLessThan", n, actual);
        }

        public void toBeLessThanOrEqual(Number n) {
            checkSimple(num(n, "toBeLessThanOrEqual") <= 0, "toBeLessThanOrEqual", n, actual);
        }

        public void toBeCloseTo(double expected) {
            toBeCloseTo(expected, 2);
        }

        public void toBeCloseTo(double expected, int digits) {
            boolean pass = actual instanceof Number a && Math.abs(a.doubleValue() - expected) < Math.pow(10, -digits) / 2;
            check(pass, "toBeCloseTo", expected + ", " + digits,
                    "Expected: " + expected + "\nReceived: " + Pretty.fmt(actual) + "\nPrecision: " + digits + " digits");
        }

        // ---------------- strings / collections

        public void toMatch(String regex) {
            toMatch(Pattern.compile(regex));
        }

        public void toMatch(Pattern re) {
            boolean pass = actual instanceof CharSequence s && re.matcher(s).find();
            check(pass, "toMatch", re.pattern(), "Expected pattern: " + (neg ? "not " : "") + re.pattern() + "\nReceived string: " + Pretty.fmt(actual));
        }

        public void toStartWith(String p) {
            check(actual instanceof CharSequence s && s.toString().startsWith(p), "toStartWith", Pretty.quote(p),
                    "Expected prefix: " + Pretty.quote(p) + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toEndWith(String p) {
            check(actual instanceof CharSequence s && s.toString().endsWith(p), "toEndWith", Pretty.quote(p),
                    "Expected suffix: " + Pretty.quote(p) + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toBeString() {
            check(actual instanceof CharSequence, "toBeString", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeNumber() {
            check(actual instanceof Number, "toBeNumber", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeArray() {
            check(Pretty.norm(actual, false) instanceof List, "toBeArray", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeObject() {
            check(Pretty.norm(actual, false) instanceof Pretty.Obj, "toBeObject", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeFunction() {
            boolean f = actual instanceof Runnable || actual instanceof java.util.function.Supplier
                    || actual instanceof java.util.function.Function || actual instanceof java.util.function.BiFunction
                    || actual instanceof java.util.function.Consumer || actual instanceof java.util.concurrent.Callable
                    || actual instanceof Mock || actual instanceof Thunk || actual instanceof Effect
                    || (actual != null && actual.getClass().isSynthetic());
            check(f, "toBeFunction", "", "Received: " + Pretty.fmt(actual));
        }

        public void toBeEmpty() {
            Object n = Pretty.norm(actual, false);
            boolean e = n instanceof String s ? s.isEmpty()
                    : n instanceof List<?> l ? l.isEmpty()
                    : n instanceof Pretty.Obj o ? o.map().isEmpty()
                    : n instanceof Pretty.SetN s ? s.items().isEmpty() : n == null;
            check(e, "toBeEmpty", "", "Received: " + Pretty.fmt(actual));
        }

        public void toHaveLength(int len) {
            Object n = Pretty.norm(actual, true);
            int size;
            if (n instanceof String s) size = s.length();
            else if (n instanceof List<?> l) size = l.size();
            else if (n instanceof Pretty.SetN s) size = s.items().size();
            else if (n instanceof Pretty.Obj o && o.orig() instanceof JsonNode j) size = j.size();
            else if (n instanceof Pretty.Obj o && o.orig() instanceof Map<?, ?> m) size = m.size();
            else throw new ExpectError(head("toHaveLength", String.valueOf(len)) + "\n\nReceived value has no length: " + Pretty.fmt(actual));
            check(size == len, "toHaveLength", String.valueOf(len), "Expected length: " + (neg ? "not " : "") + len + "\nReceived length: " + size
                    + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toContain(Object item) {
            boolean pass;
            if (actual instanceof CharSequence s && item instanceof CharSequence i) pass = s.toString().contains(i);
            else {
                Object n = Pretty.norm(actual, false);
                pass = false;
                Iterable<?> it = n instanceof List<?> l ? l : n instanceof Pretty.SetN s ? s.items() : List.of();
                for (Object x : it) {
                    Object ni = Pretty.norm(item, false);
                    boolean scalar = !(x instanceof Pretty.Obj) && !(x instanceof List);
                    if (scalar ? Pretty.eq(x, ni, false) : x == ni) pass = true;
                }
                if (!pass && actual instanceof Collection<?> c) {
                    for (Object x : c) if (x == item) pass = true;
                }
            }
            check(pass, "toContain", Pretty.fmt(item), "Expected to contain: " + Pretty.fmt(item) + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toContainEqual(Object item) {
            Object n = Pretty.norm(actual, false);
            Object ni = Pretty.norm(item, false);
            boolean pass = false;
            Iterable<?> it = n instanceof List<?> l ? l : n instanceof Pretty.SetN s ? s.items() : List.of();
            for (Object x : it) if (Pretty.eq(x, ni, false)) pass = true;
            check(pass, "toContainEqual", Pretty.fmt(item), "Expected to contain equal: " + Pretty.fmt(item) + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toBeInstanceOf(Class<?> cls) {
            Object o = actual;
            boolean pass = o != null && wrap(cls).isInstance(o);
            check(pass, "toBeInstanceOf", cls.getSimpleName(),
                    "Expected constructor: " + cls.getSimpleName() + "\nReceived value: " + Pretty.fmt(actual)
                            + (o == null ? "" : "\nReceived class: " + o.getClass().getSimpleName()));
        }

        public void toHaveProperty(String path) {
            Object[] r = lookup(actual, path);
            check(r != null, "toHaveProperty", Pretty.quote(path), "Expected path: " + Pretty.quote(path) + "\nReceived: " + Pretty.fmt(actual));
        }

        public void toHaveProperty(String path, Object value) {
            Object[] r = lookup(actual, path);
            boolean pass = r != null && Pretty.eq(Pretty.norm(r[0], false), Pretty.norm(value, false), false);
            check(pass, "toHaveProperty", Pretty.quote(path) + ", " + Pretty.fmt(value),
                    "Expected path: " + Pretty.quote(path) + "\nExpected value: " + Pretty.fmt(value)
                            + "\nReceived " + (r == null ? "path missing in: " + Pretty.fmt(actual) : "value: " + Pretty.fmt(r[0])));
        }

        /// Returns {value} if the dotted path resolves to a present (non-null) property, else null.
        private static Object[] lookup(Object root, String path) {
            Object cur = root;
            for (String seg : path.replace("[", ".").replace("]", "").split("\\.")) {
                if (seg.isEmpty()) continue;
                cur = prop(cur, seg);
                if (Pretty.norm(cur, false) == null) return null;
            }
            return new Object[] {cur};
        }

        private static Object prop(Object o, String key) {
            if (o == null) return null;
            if (o instanceof Optional<?> p) return p.isPresent() ? prop(p.get(), key) : null;
            if (o instanceof effect4j.Option<?> p) return p.isSome() ? prop(p.getOrNull(), key) : null;
            if (o instanceof JsonNode j) {
                JsonNode c = j.isArray() && key.matches("\\d+") ? j.get(Integer.parseInt(key)) : j.get(key);
                return c == null || c.isNull() ? null : c;
            }
            if (o instanceof Map<?, ?> m) return m.get(key);
            if (o instanceof List<?> l && key.matches("\\d+")) {
                int i = Integer.parseInt(key);
                return i < l.size() ? l.get(i) : null;
            }
            if (o.getClass().isArray() && key.matches("\\d+")) {
                int i = Integer.parseInt(key);
                return i < java.lang.reflect.Array.getLength(o) ? java.lang.reflect.Array.get(o, i) : null;
            }
            if (key.equals("length")) {
                if (o instanceof CharSequence s) return s.length();
                if (o instanceof Collection<?> c) return c.size();
            }
            for (String name : new String[] {key, "get" + Character.toUpperCase(key.charAt(0)) + key.substring(1),
                    "is" + Character.toUpperCase(key.charAt(0)) + key.substring(1)}) {
                try {
                    Method m = o.getClass().getMethod(name);
                    m.setAccessible(true);
                    return m.invoke(o);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // try next
                }
            }
            try {
                var f = o.getClass().getField(key);
                return f.get(o);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }

        // ---------------- throw

        public void toThrow() {
            doThrow(null, "");
        }

        public void toThrow(String messageSubstring) {
            doThrow(t -> msg(t).contains(messageSubstring), Pretty.quote(messageSubstring));
        }

        public void toThrow(Pattern re) {
            doThrow(t -> re.matcher(msg(t)).find(), re.pattern());
        }

        public void toThrow(Class<? extends Throwable> cls) {
            doThrow(cls::isInstance, cls.getSimpleName());
        }

        public void toThrow(Throwable expected) {
            doThrow(t -> msg(t).equals(msg(expected)), Pretty.fmt(expected));
        }

        private static String msg(Object t) {
            if (t instanceof Throwable x) return String.valueOf(x.getMessage());
            return String.valueOf(t);
        }

        @FunctionalInterface
        private interface ThrowPred {
            boolean test(Object t);
        }

        private void doThrow(ThrowPred pred, String arg) {
            Object thrown = null;
            boolean did = false;
            if (actual instanceof Thunk th) {
                try {
                    th.run();
                } catch (Throwable t) {
                    thrown = t;
                    did = true;
                }
            } else if (actual instanceof Throwable t) {
                thrown = t;
                did = true;
            } else if (actual instanceof Effect<?, ?> eff) {
                try {
                    T.run(eff);
                } catch (Throwable t) {
                    thrown = T.errorValue(t);
                    did = true;
                }
            } else {
                did = actual != null && !(actual instanceof Optional<?> o && o.isEmpty());
                thrown = actual; // from rejects(): the rejection value
            }
            boolean pass = did && (pred == null || pred.test(thrown));
            check(pass, "toThrow", arg, did
                    ? "Thrown: " + (thrown instanceof Throwable x ? x.getClass().getSimpleName() + ": " + x.getMessage() : Pretty.fmt(thrown))
                            + (arg.isEmpty() ? "" : "\nExpected: " + (neg ? "not " : "") + arg)
                    : "Expected function to throw, but it did not");
        }

        // ---------------- mock matchers

        private Mock mock(String name) {
            if (actual instanceof Mock m) return m;
            throw new ExpectError(head(name, "") + "\n\nReceived value must be a mock function: " + Pretty.fmt(actual));
        }

        public void toHaveBeenCalled() {
            Mock m = mock("toHaveBeenCalled");
            check(!m.calls().isEmpty(), "toHaveBeenCalled", "", "Number of calls: " + m.calls().size());
        }

        public void toHaveBeenCalledTimes(int n) {
            Mock m = mock("toHaveBeenCalledTimes");
            check(m.calls().size() == n, "toHaveBeenCalledTimes", String.valueOf(n),
                    "Expected number of calls: " + (neg ? "not " : "") + n + "\nReceived number of calls: " + m.calls().size());
        }

        public void toHaveBeenCalledWith(Object... args) {
            Mock m = mock("toHaveBeenCalledWith");
            Object exp = Pretty.norm(Arrays.asList(args), false);
            boolean pass = false;
            for (List<Object> c : m.calls()) if (Pretty.eq(Pretty.norm(c, false), exp, false)) pass = true;
            check(pass, "toHaveBeenCalledWith", Pretty.fmt(Arrays.asList(args)),
                    "Expected: " + Pretty.fmt(Arrays.asList(args)) + "\nReceived calls: " + Pretty.fmt(m.calls()));
        }

        public void toHaveBeenLastCalledWith(Object... args) {
            Mock m = mock("toHaveBeenLastCalledWith");
            boolean pass = !m.calls().isEmpty() && Pretty.eq(Pretty.norm(m.calls().get(m.calls().size() - 1), false),
                    Pretty.norm(Arrays.asList(args), false), false);
            check(pass, "toHaveBeenLastCalledWith", Pretty.fmt(Arrays.asList(args)),
                    "Expected: " + Pretty.fmt(Arrays.asList(args)) + "\nReceived calls: " + Pretty.fmt(m.calls()));
        }

        public void toHaveBeenNthCalledWith(int n, Object... args) {
            Mock m = mock("toHaveBeenNthCalledWith");
            boolean pass = n >= 1 && n <= m.calls().size()
                    && Pretty.eq(Pretty.norm(m.calls().get(n - 1), false), Pretty.norm(Arrays.asList(args), false), false);
            check(pass, "toHaveBeenNthCalledWith", n + ", " + Pretty.fmt(Arrays.asList(args)),
                    "Expected call " + n + ": " + Pretty.fmt(Arrays.asList(args)) + "\nReceived calls: " + Pretty.fmt(m.calls()));
        }
    }
}
