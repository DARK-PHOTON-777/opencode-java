package opencode.util;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of util/src/uuid.test.ts. The upstream cases stub globalThis.crypto / isSecureContext / Math.random, which have
 * no JVM counterpart (Uuid.uuid() uses UUID.randomUUID directly), so they cannot be exercised.
 */
class UuidTest {
  @Test
  @Disabled("needs: runtime stubbing of globalThis.crypto/isSecureContext (no JVM equivalent)")
  @DisplayName("uuid uses randomUUID in secure contexts")
  void secure() {}

  @Test
  @Disabled("needs: runtime stubbing of crypto/Math.random (no JVM equivalent)")
  @DisplayName("uuid falls back in insecure contexts")
  void insecure() {}

  @Test
  @Disabled("needs: runtime stubbing of crypto/Math.random (no JVM equivalent)")
  @DisplayName("uuid falls back when randomUUID throws")
  void throwing() {}

  @Test
  @Disabled("needs: runtime stubbing of crypto/Math.random (no JVM equivalent)")
  @DisplayName("uuid falls back when randomUUID is unavailable")
  void unavailable() {}
}
