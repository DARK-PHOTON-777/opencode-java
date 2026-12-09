package opencode.util;

import effect4j.Effect;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Port of util/src/npm-config.ts ({@code NpmConfig}). stub:@npmcli/config: npm's internal config loader is
 * unavailable on the JVM, so {@code load} approximates its flattened result from the layers that matter
 * (lowest to highest precedence: ~/.npmrc, {@code dir/.npmrc}, {@code npm_config_*} environment variables).
 * Failures fall back to an empty config like upstream's {@code orElseSucceed}.
 */
public final class NpmConfig {
  private NpmConfig() {}

  public static Effect<Map<String, Object>, Throwable> load(String dir) {
    return Effect.<Map<String, Object>, Throwable>tryPromise(() -> {
      Map<String, Object> config = new LinkedHashMap<>();
      readRc(Path.of(System.getProperty("user.home", "."), ".npmrc"), config);
      readRc(Path.of(dir, ".npmrc"), config);
      for (Map.Entry<String, String> e : System.getenv().entrySet()) {
        String k = e.getKey();
        if (k.toLowerCase().startsWith("npm_config_") && k.length() > 11)
          config.put(k.substring(11).toLowerCase().replace('_', '-'), e.getValue());
      }
      return config;
    }, cause -> cause).orElseSucceed(new LinkedHashMap<>());
  }

  private static void readRc(Path file, Map<String, Object> into) throws IOException {
    if (!Files.isRegularFile(file)) return;
    for (String raw : Files.readAllLines(file)) {
      String line = raw.trim();
      if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue;
      int eq = line.indexOf('=');
      if (eq < 0) {
        into.put(line, true);
        continue;
      }
      String value = line.substring(eq + 1).trim();
      if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"") || value.startsWith("'") && value.endsWith("'")))
        value = value.substring(1, value.length() - 1);
      into.put(line.substring(0, eq).trim(), value);
    }
  }

  public static Effect<String, Throwable> registry(String dir) {
    return load(dir).map(config -> {
      String registry = config.get("registry") instanceof String s ? s : "https://registry.npmjs.org";
      return registry.endsWith("/") ? registry.substring(0, registry.length() - 1) : registry;
    });
  }
}
