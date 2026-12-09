package opencode.util;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Port of util/src/uuid.ts. */
public final class Uuid {
  private Uuid() {}

  /** Math.random().toString(16).slice(2) */
  static String fallback() {
    double r = ThreadLocalRandom.current().nextDouble();
    long frac = (long) (r * (1L << 52));
    String s = Long.toHexString(frac);
    return s.toLowerCase(Locale.ROOT);
  }

  public static String uuid() {
    try {
      return UUID.randomUUID().toString();
    } catch (RuntimeException e) {
      return fallback();
    }
  }
}
