package opencode.util.observability;

import java.util.UUID;

/** Port of util/src/observability/shared.ts. The id materializes lazily on first call and stays stable. */
public final class Shared {
  private Shared() {}

  private static String generated;

  public static synchronized String runID() {
    if (generated == null) generated = UUID.randomUUID().toString().substring(0, 8);
    return generated;
  }
}
