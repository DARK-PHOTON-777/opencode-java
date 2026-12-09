package opencode.core.ripgrep;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Release {
    private Release() {}

    public static final String VERSION = "16.0.0";

    public record Platform(String platform, String extension, String sha256) {}

    /** The unpack command and its arguments. */
    public record Extraction(String command, List<String> args) {}

    // SHA-256 of each release asset, from the `<asset>.sha256` files published with ripgrep 16.0.0. Release assets
    // can be replaced after publication, so a download is only written and run when it matches the pinned hash.
    public static final Map<String, Platform> PLATFORM = platforms();

    private static Map<String, Platform> platforms() {
        Map<String, Platform> m = new LinkedHashMap<>();
        m.put("arm64-darwin", new Platform("aarch64-apple-darwin", "tar.gz", "5a145656d5067144001bfce6648767fd3254599aa736f1ffdb7fb907760b8ca1"));
        m.put("arm64-linux", new Platform("aarch64-unknown-linux-gnu", "tar.gz", "0b0bddcfaf42be1f3c56bf929d70defd1a2d96f2577aecbd7029a3734ddb4740"));
        m.put("arm64-linux-musl", new Platform("aarch64-unknown-linux-musl", "tar.gz", "374f1886be881e8e8683d7107278f7af1b6017fda75eb97de71f5783f42b0110"));
        m.put("x64-darwin", new Platform("x86_64-apple-darwin", "tar.gz", "aa9183b0e0bfac03c5818895ad18b75001c402d230063898abfe5a58cd413caa"));
        m.put("x64-linux", new Platform("x86_64-unknown-linux-musl", "tar.gz", "54268ab4643c00a290a29b0086066d64b3f56236dd805ec64629a86f9bd29fd0"));
        m.put("arm64-win32", new Platform("aarch64-pc-windows-msvc", "zip", "3302ede09745d33ca2b287bf3c6434c54cb35c3b408a7d3a265939961add5a1a"));
        m.put("ia32-win32", new Platform("i686-pc-windows-msvc", "zip", "13516d80b8851949e5929b27accfa07b5df2228791f93f8422a6c7a25b7b2980"));
        m.put("x64-win32", new Platform("x86_64-pc-windows-msvc", "zip", "f418ae83e63046a94a7b5f3a44bf3a169f66e689164856ecee02547131c73931"));
        return java.util.Collections.unmodifiableMap(m);
    }

    /**
     * The command that unpacks a release asset into {@code dir}, run with {@code dir} as its working directory,
     * on this host. Windows hosts use the bsdtar in System32 (Windows 10 1803+), not PowerShell, which policy can
     * block. Git's GNU tar can come first on PATH, can't read zip and takes "C:" for a remote host, so the system
     * copy is called by path.
     */
    public static Extraction extraction(String archive, String dir, String extension) {
        if (System.getProperty("os.name", "").toLowerCase().startsWith("windows")) {
            String root = System.getenv("SystemRoot");
            if (root == null) root = "C:\\Windows";
            return new Extraction(
                Path.of(root, "System32", "tar.exe").toString(),
                List.of("-xf", Path.of(dir).relativize(Path.of(archive)).toString()));
        }
        if (extension.equals("zip")) return new Extraction("unzip", List.of("-oq", archive, "-d", dir));
        return new Extraction("tar", List.of("-xzf", archive, "-C", dir));
    }
}
