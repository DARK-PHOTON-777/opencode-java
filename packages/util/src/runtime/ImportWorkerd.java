package opencode.util.runtime;

/** Port of util/src/runtime/import.workerd.ts: dynamic module loading is unavailable on workerd. */
public final class ImportWorkerd {
  private ImportWorkerd() {}

  private static RuntimeException unavailable() {
    return new RuntimeException("Dynamic module loading is unavailable on workerd");
  }

  /** Upstream returns a rejected promise; here it throws. */
  public static Object importModule(String _specifier) {
    throw unavailable();
  }

  public static String resolveModule(String _specifier, String _directory) {
    throw unavailable();
  }
}
