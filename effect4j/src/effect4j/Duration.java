package effect4j;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// Effect `Duration`: a non-negative-or-negative span stored in nanoseconds, or infinity.
public final class Duration implements Comparable<Duration> {
    private final double nanos; // may be +Infinity

    private Duration(double nanos) {
        this.nanos = nanos;
    }

    public static final Duration zero = new Duration(0);
    public static final Duration infinity = new Duration(Double.POSITIVE_INFINITY);

    public static Duration nanos(double n) { return new Duration(n); }
    public static Duration micros(double n) { return new Duration(n * 1e3); }
    public static Duration millis(double n) { return new Duration(n * 1e6); }
    public static Duration seconds(double n) { return new Duration(n * 1e9); }
    public static Duration minutes(double n) { return new Duration(n * 60e9); }
    public static Duration hours(double n) { return new Duration(n * 3600e9); }
    public static Duration days(double n) { return new Duration(n * 86400e9); }
    public static Duration weeks(double n) { return new Duration(n * 604800e9); }

    private static final Pattern PARSE =
            Pattern.compile("^\\s*(-?\\d+(?:\\.\\d+)?)\\s*(nanos?|micros?|millis?|seconds?|minutes?|hours?|days?|weeks?|ns|ms|s|m|h|d|w)\\s*$");

    /// Accepts a Duration, a Number (millis), a java.time.Duration, or a string like "5 seconds" / "10 millis" / "Infinity".
    public static Duration fromInputUnsafe(Object in) {
        if (in instanceof Duration d) return d;
        if (in instanceof Number n) return millis(n.doubleValue());
        if (in instanceof java.time.Duration jd) return nanos((double) jd.toNanos());
        if (in instanceof String s) {
            if (s.trim().equals("Infinity")) return infinity;
            Matcher m = PARSE.matcher(s);
            if (m.matches()) {
                double v = Double.parseDouble(m.group(1));
                String u = m.group(2);
                if (u.startsWith("nano") || u.equals("ns")) return nanos(v);
                if (u.startsWith("micro")) return micros(v);
                if (u.startsWith("milli") || u.equals("ms")) return millis(v);
                if (u.startsWith("sec") || u.equals("s")) return seconds(v);
                if (u.startsWith("min") || u.equals("m")) return minutes(v);
                if (u.startsWith("hour") || u.equals("h")) return hours(v);
                if (u.startsWith("day") || u.equals("d")) return days(v);
                return weeks(v);
            }
        }
        throw new IllegalArgumentException("Invalid Duration input: " + in);
    }

    public static Option<Duration> fromInput(Object in) {
        try {
            return Option.some(fromInputUnsafe(in));
        } catch (RuntimeException e) {
            return Option.none();
        }
    }

    /// Infinity maps to Long.MAX_VALUE.
    public static long toMillis(Duration d) {
        return d.isFiniteValue() ? (long) (d.nanos / 1e6) : Long.MAX_VALUE;
    }

    public static double toSeconds(Duration d) { return d.nanos / 1e9; }
    public static double toMinutes(Duration d) { return d.nanos / 60e9; }
    public static double toHours(Duration d) { return d.nanos / 3600e9; }
    public static double toDays(Duration d) { return d.nanos / 86400e9; }
    public static double toNanos(Duration d) { return d.nanos; }

    public static boolean isFinite(Duration d) { return d.isFiniteValue(); }
    public static boolean isZero(Duration d) { return d.nanos == 0; }
    public static boolean isLessThan(Duration a, Duration b) { return a.nanos < b.nanos; }
    public static boolean isLessThanOrEqualTo(Duration a, Duration b) { return a.nanos <= b.nanos; }
    public static boolean isGreaterThan(Duration a, Duration b) { return a.nanos > b.nanos; }
    public static boolean isGreaterThanOrEqualTo(Duration a, Duration b) { return a.nanos >= b.nanos; }
    public static Duration min(Duration a, Duration b) { return a.nanos <= b.nanos ? a : b; }
    public static Duration max(Duration a, Duration b) { return a.nanos >= b.nanos ? a : b; }
    public static Duration sum(Duration a, Duration b) { return new Duration(a.nanos + b.nanos); }
    public static Duration times(Duration d, double n) { return new Duration(d.nanos * n); }

    /// Finite durations only.
    public static java.time.Duration toJava(Duration d) {
        if (!d.isFiniteValue()) throw new IllegalArgumentException("infinite duration");
        return java.time.Duration.ofNanos((long) d.nanos);
    }

    /// Like Effect: "1d 2h 3m 4s 5ms", "0" for zero, "Infinity".
    public static String format(Duration d) {
        if (!d.isFiniteValue()) return "Infinity";
        if (d.nanos == 0) return "0";
        long totalNanos = (long) d.nanos;
        long ms = totalNanos / 1_000_000L;
        long restNanos = totalNanos % 1_000_000L;
        StringBuilder sb = new StringBuilder();
        long days = ms / 86_400_000L;
        long hours = (ms / 3_600_000L) % 24;
        long minutes = (ms / 60_000L) % 60;
        long seconds = (ms / 1000L) % 60;
        long millis = ms % 1000L;
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0) sb.append(hours).append("h ");
        if (minutes > 0) sb.append(minutes).append("m ");
        if (seconds > 0) sb.append(seconds).append("s ");
        if (millis > 0) sb.append(millis).append("ms ");
        if (restNanos > 0) sb.append(restNanos).append("ns ");
        return sb.toString().trim();
    }

    private boolean isFiniteValue() {
        return !Double.isInfinite(nanos) && !Double.isNaN(nanos);
    }

    @Override
    public int compareTo(Duration o) {
        return Double.compare(nanos, o.nanos);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Duration d && Double.compare(d.nanos, nanos) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(nanos);
    }

    @Override
    public String toString() {
        return "Duration(" + format(this) + ")";
    }
}
