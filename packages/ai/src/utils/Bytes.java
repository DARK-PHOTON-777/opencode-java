package opencode.ai.utils;

import java.util.List;

public final class Bytes {
    private Bytes() {}

    public static byte[] concatBytes(List<byte[]> chunks) {
        if (chunks.size() == 1) return chunks.get(0);
        int total = 0;
        for (byte[] c : chunks) total += c.length;
        byte[] bytes = new byte[total];
        int offset = 0;
        for (byte[] c : chunks) {
            System.arraycopy(c, 0, bytes, offset, c.length);
            offset += c.length;
        }
        return bytes;
    }
}
