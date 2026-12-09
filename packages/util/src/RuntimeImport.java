package opencode.util;

import java.io.IOException;
import opencode.util.runtime.ImportNode;

/** Port of util/src/runtime-import.ts: re-exports {@code importModule, resolveModule} of the "#runtime-import" target (JVM: node variant). */
public final class RuntimeImport {
  private RuntimeImport() {}

  public static Object importModule(String specifier) throws Exception {
    return ImportNode.importModule(specifier);
  }

  public static String resolveModule(String specifier, String directory) throws IOException {
    return ImportNode.resolveModule(specifier, directory);
  }
}
