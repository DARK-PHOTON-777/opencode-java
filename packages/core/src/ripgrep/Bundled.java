package opencode.core.ripgrep;

/**
 * Release builds replace this module with the ripgrep executable embedded for their target and its SHA-256.
 * Upstream default export {@code bundled}: undefined in source builds (null here).
 */
public final class Bundled {
    private Bundled() {}

    public record Entry(String path, String sha256) {}

    public static final Entry bundled = null;
}
