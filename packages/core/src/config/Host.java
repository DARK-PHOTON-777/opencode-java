package opencode.core.config;

/**
 * Upstream {@code core/src/config/host.bun.ts} (namespace {@code ConfigHost}).
 * skip:bun-ffi -- the bun:ffi variant (kernel32 / getpwuid via dlopen) has no JVM equivalent.
 */
public final class Host {
    private Host() {}

    /** Windows' own directory (C:\Windows). skip: bun runtime. */
    public static String windowsDirectory() {
        throw new UnsupportedOperationException("runtime: bun");
    }

    /** The effective user's account name from the user database. skip: bun runtime. */
    public static String userName() {
        throw new UnsupportedOperationException("runtime: bun");
    }
}
