package opencode.core.util;

import java.util.regex.Pattern;

/** Port of util/wildcard.ts (namespace {@code Wildcard}). */
public final class Wildcard {
    private Wildcard() {}

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** Windows matches without case by default; {@code ignoreCase} overrides that per call. */
    public static boolean match(String input, String pattern) {
        return match(input, pattern, windows());
    }

    public static boolean match(String input, String pattern, boolean ignoreCase) {
        String normalized = input.replace("\\", "/");
        String source = pattern.replace("\\", "/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (".+^${}()|[]\\".indexOf(c) >= 0) sb.append('\\').append(c);
            else if (c == '*') sb.append(".*");
            else if (c == '?') sb.append('.');
            else sb.append(c);
        }
        String escaped = sb.toString();
        if (escaped.endsWith(" .*")) escaped = escaped.substring(0, escaped.length() - 3) + "( .*)?";
        int flags = Pattern.DOTALL | (ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
        return Pattern.compile("^" + escaped + "$", flags).matcher(normalized).find();
    }
}
