package opencode.schema;

import java.security.SecureRandom;

/** Upstream {@code export * as Identifier from "./identifier.js"}. */
public final class Identifier {
    private Identifier() {}

    private static final int length = 26;
    private static final String chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static long lastTimestamp = 0;
    private static long counter = 0;

    public static String ascending() {
        return create(false);
    }

    public static String descending() {
        return create(true);
    }

    public static String create(boolean descending) {
        return create(descending, System.currentTimeMillis());
    }

    public static synchronized String create(boolean descending, long timestamp) {
        if (timestamp != lastTimestamp) {
            lastTimestamp = timestamp;
            counter = 0;
        }
        counter++;

        long current = timestamp * 0x1000L + counter;
        long value = descending ? ~current : current;
        StringBuilder out = new StringBuilder();
        for (int index = 0; index < 6; index++) {
            int b = (int) ((value >> (40 - 8 * index)) & 0xffL);
            out.append(String.format("%02x", b));
        }
        byte[] bytes = new byte[length - 12];
        RANDOM.nextBytes(bytes);
        for (byte b : bytes) out.append(chars.charAt((b & 0xff) % 62));
        return out.toString();
    }
}
