package opencode.util;

/** Upstream base64.ts (native codec / btoa fallback collapse to java.util.Base64). */
public final class Base64 {
    private Base64() {}

    /** Encodes bytes as standard base64. */
    public static String bytesToBase64(byte[] bytes) {
        return java.util.Base64.getEncoder().encodeToString(bytes);
    }

    /** Decodes standard base64 into bytes. */
    public static byte[] base64ToBytes(String value) {
        return java.util.Base64.getDecoder().decode(value.replaceAll("[ \\t\\n\\f\\r]", ""));
    }
}
