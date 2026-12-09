package opencode.util.runtime;

/** Port of util/src/runtime/import.bun.ts. Bun-only (Bun.resolveSync); not meaningful on the JVM. */
public final class ImportBun {
  private ImportBun() {}

  public static Object importModule(String specifier) {
    throw new UnsupportedOperationException("runtime: bun");
  }

  public static String resolveModule(String specifier, String directory) {
    throw new UnsupportedOperationException("runtime: bun");
  }
}
