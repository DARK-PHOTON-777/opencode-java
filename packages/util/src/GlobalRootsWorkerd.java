package opencode.util;

import java.nio.file.Path;

/**
 * Upstream global-roots.workerd.ts: every global path roots under one tmp directory (workerd has no home or XDG
 * dirs). Pure path logic, so ported fully.
 */
public final class GlobalRootsWorkerd {
    private GlobalRootsWorkerd() {}

    public static GlobalRoots.Roots roots(String app) {
        Path root = Path.of(System.getProperty("java.io.tmpdir"), app);
        return new GlobalRoots.Roots(
            root.resolve("data").toString(),
            root.resolve("cache").toString(),
            root.resolve("config").toString(),
            root.resolve("state").toString(),
            root.resolve("tmp").toString());
    }
}
