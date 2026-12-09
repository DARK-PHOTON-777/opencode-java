package opencode.core.util;

/** Port of util/token.ts (namespace {@code Token}). */
public final class Token {
    private Token() {}

    private static final int CHARS_PER_TOKEN = 4;

    /** Upstream {@code estimate}: {@code Math.max(0, Math.round(input.length / 4))}. */
    public static long estimate(String input) {
        return Math.max(0L, Math.round((double) input.length() / CHARS_PER_TOKEN));
    }
}
