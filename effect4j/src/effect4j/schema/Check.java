package effect4j.schema;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/** A refinement on the Type side of a schema. {@code run} returns null when ok, else the failure message. */
public record Check(String name, Function<Object, String> run, Map<String, Object> annotations) {

    public static Check make(String name, Function<Object, String> run) {
        return new Check(name, run, Map.of());
    }

    private static String got(Object v) {
        return ", got " + Natives.show(v);
    }

    private static Check pred(String name, java.util.function.Predicate<Object> p, String expected) {
        return make(name, v -> p.test(v) ? null : "Expected " + expected + got(v));
    }

    static int length(Object v) {
        if (v instanceof CharSequence s) {
            return s.length();
        }
        if (v instanceof java.util.Collection<?> c) {
            return c.size();
        }
        if (v instanceof Map<?, ?> m) {
            return m.size();
        }
        return -1;
    }

    private static double d(Object v) {
        return v instanceof Number n ? n.doubleValue() : Double.NaN;
    }

    public static Check isPattern(Pattern re) {
        return pred("isPattern", v -> v instanceof String s && re.matcher(s).find(), "a string matching the RegExp " + re.pattern());
    }

    public static Check isMinLength(int n) {
        return pred("isMinLength", v -> length(v) >= n, "a value with a length of at least " + n);
    }

    public static Check isMaxLength(int n) {
        return pred("isMaxLength", v -> length(v) >= 0 && length(v) <= n, "a value with a length of at most " + n);
    }

    public static Check isLengthBetween(int min, int max) {
        return pred("isLengthBetween", v -> length(v) >= min && length(v) <= max, "a value with a length between " + min + " and " + max);
    }

    public static Check isNonEmpty() {
        return isMinLength(1);
    }

    public static Check isStartingWith(String p) {
        return pred("isStartingWith", v -> v instanceof String s && s.startsWith(p), "a string starting with " + Natives.show(p));
    }

    public static Check isEndingWith(String p) {
        return pred("isEndingWith", v -> v instanceof String s && s.endsWith(p), "a string ending with " + Natives.show(p));
    }

    public static Check isIncludes(String p) {
        return pred("isIncludes", v -> v instanceof String s && s.contains(p), "a string including " + Natives.show(p));
    }

    public static Check isGreaterThan(Number n) {
        return pred("isGreaterThan", v -> d(v) > n.doubleValue(), "a value greater than " + Natives.show(n));
    }

    public static Check isGreaterThanOrEqualTo(Number n) {
        return pred("isGreaterThanOrEqualTo", v -> d(v) >= n.doubleValue(), "a value greater than or equal to " + Natives.show(n));
    }

    public static Check isLessThan(Number n) {
        return pred("isLessThan", v -> d(v) < n.doubleValue(), "a value less than " + Natives.show(n));
    }

    public static Check isLessThanOrEqualTo(Number n) {
        return pred("isLessThanOrEqualTo", v -> d(v) <= n.doubleValue(), "a value less than or equal to " + Natives.show(n));
    }

    public static Check isBetween(Number min, Number max) {
        return pred("isBetween", v -> d(v) >= min.doubleValue() && d(v) <= max.doubleValue(),
                "a value between " + Natives.show(min) + " and " + Natives.show(max));
    }

    public static Check isInt() {
        return pred("isInt", v -> v instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() == Math.rint(n.doubleValue()), "an integer");
    }

    public static Check isFinite() {
        return pred("isFinite", v -> v instanceof Number n && Double.isFinite(n.doubleValue()), "a finite number");
    }

    public static Check isUniqueItems() {
        return pred("isUniqueItems", v -> v instanceof List<?> l && l.stream().distinct().count() == l.size(), "an array with unique items");
    }

    /** fn returns true/null = ok, false = generic failure, String = failure message. */
    public static Check makeFilter(Function<Object, Object> fn, Map<String, Object> annotations) {
        return new Check("filter", v -> {
            Object r = fn.apply(v);
            if (r == null || Boolean.TRUE.equals(r)) {
                return null;
            }
            if (r instanceof String s) {
                return s;
            }
            Object msg = annotations.get("message");
            return msg != null ? msg.toString() : "Expected a value satisfying the filter" + got(v);
        }, annotations);
    }
}
