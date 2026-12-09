package opencode.core.filesystem;

/** Port of filesystem/watcher-binding.ts (stub:@parcel/watcher, a Node native module). */
public final class WatcherBinding {
    private WatcherBinding() {}

    /** The package name upstream requires (env OPENCODE_PARCEL_WATCHER_PATH wins). */
    public static String moduleName() {
        String override = System.getenv("OPENCODE_PARCEL_WATCHER_PATH");
        if (override != null) return override;
        String os = System.getProperty("os.name", "").toLowerCase();
        String platform = os.contains("mac") ? "darwin" : os.contains("win") ? "win32" : "linux";
        String a = System.getProperty("os.arch", "");
        String arch = a.equals("amd64") || a.equals("x86_64") ? "x64" : a.equals("aarch64") ? "arm64" : a;
        return "@parcel/watcher-" + platform + "-" + arch + (platform.equals("linux") ? "-glibc" : "");
    }

    /** Default export `load`. */
    public static Object load() {
        throw new UnsupportedOperationException("stub:@parcel/watcher");
    }
}
