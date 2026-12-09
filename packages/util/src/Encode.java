package opencode.util;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Upstream encode.ts. */
public final class Encode {
    private Encode() {}

    public static String base64Encode(String value) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String base64Decode(String value) {
        String std = value.replace('-', '+').replace('_', '/');
        // atob accepts unpadded input
        return new String(java.util.Base64.getDecoder().decode(std.replaceAll("=+$", "")), StandardCharsets.UTF_8);
    }

    public static Optional<String> checksum(String content) {
        if (content == null || content.isEmpty()) return Optional.empty();
        int hash = 0x811c9dc5;
        for (int index = 0; index < content.length(); index++) {
            hash ^= content.charAt(index);
            hash *= 0x01000193;
        }
        return Optional.of(Long.toString(hash & 0xffffffffL, 36));
    }

    public static Optional<String> sampledChecksum(String content) {
        return sampledChecksum(content, 500_000);
    }

    public static Optional<String> sampledChecksum(String content, int limit) {
        if (content == null || content.isEmpty()) return Optional.empty();
        if (content.length() <= limit) return checksum(content);
        int len = content.length();
        int size = 4096;
        int[] points = {0, (int) Math.floor(len * 0.25), (int) Math.floor(len * 0.5), (int) Math.floor(len * 0.75), len};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < points.length; i++) {
            int start = Math.max(0, Math.min(len - size, points[i] - size / 2));
            if (i > 0) sb.append(':');
            sb.append(checksum(content.substring(start, Math.min(len, start + size))).orElse(""));
        }
        return Optional.of(len + ":" + sb);
    }
}
