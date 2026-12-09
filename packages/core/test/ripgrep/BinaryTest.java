package opencode.core.ripgrep;

import static effect4j.test.Expect.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Port of the {@code RipgrepBinary.verify} cases of core/test/ripgrep.test.ts. The rest of that file exercises
 * ripgrep.ts (the Ripgrep service) and belongs to that module's batch.
 */
class BinaryTest {
    @Nested
    class RipgrepBinaryVerify {
        static final byte[] bytes = "ripgrep archive".getBytes(StandardCharsets.UTF_8);
        static final String hash = opencode.core.util.PrivateExecutable.sha256(bytes);

        @Test
        @DisplayName("accepts a download matching the pinned hash")
        void accepts() {
            Binary.verify(bytes, "ripgrep.tar.gz", hash);
        }

        @Test
        @DisplayName("refuses a download whose hash does not match")
        void refuses() {
            expect(() -> Binary.verify(bytes, "ripgrep.tar.gz", "0".repeat(64)))
                    .toThrow("ripgrep download ripgrep.tar.gz failed SHA-256 verification");
        }
    }
}
