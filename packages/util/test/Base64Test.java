package opencode.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class Base64Test {
    @Test
    @DisplayName("encodes as standard base64 and decodes back to the same bytes")
    void roundTrip() {
        var bytes = new byte[70_000];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i % 256);
        var encoded = Base64.bytesToBase64(bytes);

        assertEquals(java.util.Base64.getEncoder().encodeToString(bytes), encoded);
        assertArrayEquals(bytes, Base64.base64ToBytes(encoded));
    }
}
