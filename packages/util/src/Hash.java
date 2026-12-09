package opencode.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Upstream `export namespace Hash` in hash.ts. */
public final class Hash {
    private Hash() {}

    private static String digest(String alg, byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(alg).digest(input));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String fast(String input) {
        return digest("SHA-1", input.getBytes(StandardCharsets.UTF_8));
    }

    public static String fast(byte[] input) {
        return digest("SHA-1", input);
    }

    public static String sha256(String input) {
        return digest("SHA-256", input.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] input) {
        return digest("SHA-256", input);
    }
}
