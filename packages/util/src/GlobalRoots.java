package opencode.util;

import java.nio.file.Path;

/** Upstream global-roots.ts (node/JVM variant). */
public final class GlobalRoots {
    private GlobalRoots() {}

    public record Roots(String data, String cache, String config, String state, String tmp) {}

    private static String env(String k) {
        String v = System.getenv(k);
        return v == null || v.isEmpty() ? null : v;
    }

    private static final String home = System.getProperty("user.home");

    private static String xdg(String envKey, String... rel) {
        String v = env(envKey);
        if (v != null) return v;
        if (home != null && !home.isEmpty()) return Path.of(home, rel).toString();
        return null;
    }

    private static String join(String base, String app) {
        if (base == null) throw new IllegalArgumentException("The \"path\" argument must be of type string. Received undefined");
        return Path.of(base, app).toString();
    }

    /** The XDG base directories that root opencode's global paths. */
    public static Roots roots(String app) {
        return new Roots(
            join(xdg("XDG_DATA_HOME", ".local", "share"), app),
            join(xdg("XDG_CACHE_HOME", ".cache"), app),
            join(xdg("XDG_CONFIG_HOME", ".config"), app),
            join(xdg("XDG_STATE_HOME", ".local", "state"), app),
            Path.of(System.getProperty("java.io.tmpdir"), app).toString());
    }
}
