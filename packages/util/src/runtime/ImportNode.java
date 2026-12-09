package opencode.util.runtime;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

/**
 * Port of util/src/runtime/import.node.ts. JVM mapping: {@code importModule} loads a class by name
 * (the JVM analogue of dynamic import) and returns the {@link Class}; {@code resolveModule} resolves a
 * specifier relative to a directory (relative, absolute or node_modules style) to a {@code file:} URI string,
 * trying the same extension candidates as upstream.
 */
public final class ImportNode {
  private ImportNode() {}

  private static final List<String> EXTENSIONS = List.of(".ts", ".tsx", ".js", ".jsx", ".mts", ".mjs", ".cts", ".cjs");

  /** Dynamically load a module (JVM: class) by specifier. Blocking. */
  public static Object importModule(String specifier) throws Exception {
    return Class.forName(specifier, true, Thread.currentThread().getContextClassLoader() != null
        ? Thread.currentThread().getContextClassLoader()
        : ImportNode.class.getClassLoader());
  }

  public static String resolveModule(String specifier, String directory) throws IOException {
    try {
      return resolve(specifier, directory);
    } catch (IOException error) {
      if (extname(specifier) || !missing(error)) throw error;
      // Resolve each candidate natively so existing paths still apply.
      for (String extension : EXTENSIONS) {
        try {
          return resolve(specifier + extension, directory);
        } catch (IOException cause) {
          if (!missing(cause)) throw cause;
        }
      }
      throw error;
    }
  }

  private static String resolve(String target, String directory) throws IOException {
    Path dir = Path.of(directory);
    Path p = Path.of(target);
    if (p.isAbsolute() || target.startsWith(".")) {
      Path resolved = (p.isAbsolute() ? p : dir.resolve(target)).normalize();
      return stat(resolved);
    }
    // bare specifier: walk up node_modules
    for (Path d = dir.toAbsolutePath(); d != null; d = d.getParent()) {
      Path candidate = d.resolve("node_modules").resolve(target).normalize();
      if (Files.exists(candidate)) return stat(candidate);
    }
    throw new NoSuchFileException(target);
  }

  private static String stat(Path path) throws IOException {
    if (!Files.exists(path)) throw new NoSuchFileException(path.toString());
    URI uri = path.toAbsolutePath().toUri();
    return uri.toString();
  }

  private static boolean extname(String specifier) {
    String base = specifier.substring(specifier.lastIndexOf('/') + 1);
    int i = base.lastIndexOf('.');
    return i > 0 && i < base.length() - 1;
  }

  static boolean missing(Throwable error) {
    return error instanceof NoSuchFileException || error instanceof java.io.FileNotFoundException;
  }
}
