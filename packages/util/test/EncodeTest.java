package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EncodeTest {
    @Test
    @DisplayName("uses unpadded URL-safe UTF-8 base64")
    void unpadded() {
        assertEquals("aGVsbG8", Encode.base64Encode("hello"));
        assertEquals("4pyTIMOgIGxhIG1vZGU", Encode.base64Encode("✓ à la mode"));
        assertEquals("✓ à la mode", Encode.base64Decode("4pyTIMOgIGxhIG1vZGU"));
        assertEquals("user:pass", Encode.base64Decode("dXNlcjpwYXNz"));
    }

    @Test
    @DisplayName("rejects invalid base64")
    void rejects() {
        assertThrows(Throwable.class, () -> Encode.base64Decode("%%%"));
    }

    @Test
    @DisplayName("keeps stable FNV checksums")
    void fnv() {
        assertEquals(Optional.empty(), Encode.checksum(""));
        assertEquals(Optional.of("m3bicr"), Encode.checksum("hello"));
        assertEquals(Optional.of("jmczk0"), Encode.checksum("✓ à la mode"));
    }

    @Test
    @DisplayName("samples large values without changing the size boundary")
    void sampled() {
        var value = "abcdef".repeat(100);
        assertEquals(Encode.checksum(value), Encode.sampledChecksum(value, value.length()));
        assertEquals(
            Optional.of("600:1isj1k5:1isj1k5:1isj1k5:1isj1k5:1isj1k5"), Encode.sampledChecksum(value, value.length() - 1));
    }

    @Test
    @DisplayName("hashes the end of large values")
    void hashesEnd() {
        var value = "a".repeat(500_001);
        assertNotEquals(Encode.sampledChecksum(value.substring(0, value.length() - 1) + "b"), Encode.sampledChecksum(value));
    }
}
