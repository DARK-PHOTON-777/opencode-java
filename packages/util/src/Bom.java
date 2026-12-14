package opencode.util;

import java.nio.charset.StandardCharsets;

/**
 * Port of util/src/bom.ts (namespace {@code Bom}). A UTF-8 byte-order mark is a leading U+FEFF; {@link #split} strips
 * every leading BOM and reports whether there was one.
 */
public final class Bom {
    private Bom() {}

    /** Upstream {@code { bom, text }}. */
    public record Split(boolean bom, String text) {}

    /** Upstream {@code { text, bytes }}: {@code bytes} is null when the content already had the wanted BOM state. */
    public record Sync(String text, byte[] bytes) {}

    private static final char VALUE = '﻿';

    /** Strips every leading BOM. */
    public static Split split(String text) {
        int start = 0;
        while (start < text.length() && text.charAt(start) == VALUE) start++;
        return new Split(start != 0, text.substring(start));
    }

    /** Joins text with at most one leading BOM. */
    public static String join(String text, boolean bom) {
        String stripped = split(text).text();
        return bom ? VALUE + stripped : stripped;
    }

    /** Whether the first three bytes are the UTF-8 BOM. */
    public static boolean has(byte[] content) {
        return content.length >= 3 && (content[0] & 0xff) == 0xef && (content[1] & 0xff) == 0xbb
                && (content[2] & 0xff) == 0xbf;
    }

    /** Decodes UTF-8 (invalid bytes become U+FFFD, the BOM is kept) and splits off the BOM. */
    public static Split decodeBytes(byte[] content) {
        return split(decode(content));
    }

    /** Re-encodes content so its BOM matches {@code bom}; bytes are null when nothing changes. */
    public static Sync syncBytes(byte[] content, boolean bom) {
        String decoded = decode(content);
        Split current = split(decoded);
        String canonical = bom ? VALUE + current.text() : current.text();
        return new Sync(current.text(), decoded.equals(canonical) ? null : Utf8.encode(canonical));
    }

    private static String decode(byte[] content) {
        return new String(content, StandardCharsets.UTF_8);
    }

    /** UTF-8 encoding with lone surrogates replaced by U+FFFD, as TextEncoder does. */
    static final class Utf8 {
        private Utf8() {}

        static byte[] encode(String text) {
            StringBuilder out = new StringBuilder(text.length());
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                    out.append(c).append(text.charAt(++i));
                } else if (Character.isSurrogate(c)) {
                    out.append('�');
                } else {
                    out.append(c);
                }
            }
            return out.toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    /** Bytes of {@code text} in UTF-8 (lone surrogates become U+FFFD). */
    public static byte[] encodeUtf8(String text) {
        return Utf8.encode(text);
    }
}
