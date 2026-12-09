package opencode.core.persistentpty;

/**
 * Upstream core/src/persistent-pty/pty-binding.ts: default export of {@code binaryPath} from the native
 * {@code @opencode/pty} package (stub: no native binding on the JVM, so {@link #binding} is null, i.e. undefined).
 */
public final class PtyBinding {
    private PtyBinding() {}

    /** Object form of the binding: {@code { path, version, sha256 }}. */
    public record Binary(String path, String version, String sha256) {}

    /** {@code string | Binary | undefined}; null means undefined. */
    public static final Object binding = null;
}
