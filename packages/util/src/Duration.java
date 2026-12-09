package opencode.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Upstream duration.ts. */
public final class Duration {
    private Duration() {}

    private static String num(double d) {
        return d == Math.rint(d) && !Double.isInfinite(d) ? Long.toString((long) d) : Double.toString(d);
    }

    /** Compact elapsed time, e.g. `850ms`, `12.4s`, `3m 5s`, `2h 10m` or `1d 4h`. */
    public static String duration(double input) {
        if (input < 1000) return num(input) + "ms";
        if (input < 60000) {
            return new BigDecimal(input / 1000).setScale(1, RoundingMode.HALF_UP).toPlainString() + "s";
        }
        if (input < 3600000) {
            long minutes = (long) Math.floor(input / 60000);
            long seconds = (long) Math.floor((input % 60000) / 1000);
            return minutes + "m " + seconds + "s";
        }
        if (input < 86400000) {
            long hours = (long) Math.floor(input / 3600000);
            long minutes = (long) Math.floor((input % 3600000) / 60000);
            return hours + "h " + minutes + "m";
        }
        long days = (long) Math.floor(input / 86400000);
        long hours = (long) Math.floor((input % 86400000) / 3600000);
        return days + "d " + hours + "h";
    }
}
