package opencode.core.util;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Port of util/git-executable.ts. Platform is the Node {@code process.platform} string ("win32", "darwin", ...). */
public final class GitExecutable {
    private GitExecutable() {}

    static final String darwinShim = "/usr/bin/git";
    static final String xcodeSelectLink = "/var/db/xcode_select_link";

    static final List<String> defaultDeveloperDirs =
            List.of("/Applications/Xcode.app/Contents/Developer", "/Library/Developer/CommandLineTools");

    /** Optional inputs of {@link #resolveGitExecutable}; null fields take their upstream defaults. */
    public record Options(List<String> developerDirs, Predicate<String> exists) {}

    static String readXcodeSelectLink(String link) {
        if (!new File(link).exists()) return null;
        try {
            return Path.of(link).toRealPath().toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Upstream {@code darwinDeveloperDirs(developerDir = process.env.DEVELOPER_DIR?.trim(), readLink)}. A null
     * {@code developerDir} means "not passed" and reads the DEVELOPER_DIR environment variable; "" is passed through.
     */
    public static List<String> darwinDeveloperDirs(String developerDir, Function<String, String> readLink) {
        String dd = developerDir;
        if (dd == null) {
            String env = System.getenv("DEVELOPER_DIR");
            dd = env == null ? null : env.strip();
        }
        if (dd != null && !dd.isEmpty()) return List.of(dd);
        String selected = readLink.apply(xcodeSelectLink);
        if (selected != null && !selected.isEmpty()) {
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(selected), defaultDeveloperDirs.stream()).toList();
        }
        return defaultDeveloperDirs;
    }

    public static List<String> darwinDeveloperDirs() {
        return darwinDeveloperDirs(null, GitExecutable::readXcodeSelectLink);
    }

    public static String resolveGitExecutable(String platform, String resolved) {
        return resolveGitExecutable(platform, resolved, null);
    }

    /** Upstream {@code resolveGitExecutable(platform, resolved, options?)}. */
    public static String resolveGitExecutable(String platform, String resolved, Options options) {
        if (platform.equals("win32")) return resolved != null ? Path.of(resolved).toAbsolutePath().normalize().toString() : "git";
        if (!platform.equals("darwin") || resolved == null) return "git";
        String full = Path.of(resolved).toAbsolutePath().normalize().toString();
        if (!full.equals(darwinShim)) return full;
        Predicate<String> exists = options != null && options.exists() != null ? options.exists() : f -> new File(f).exists();
        List<String> dirs = options != null && options.developerDirs() != null ? options.developerDirs() : darwinDeveloperDirs();
        for (String dir : dirs) {
            if (dir == null || dir.isEmpty() || !dir.startsWith("/")) continue;
            String candidate = Path.of(dir, "usr/bin/git").toString();
            if (!candidate.equals(darwinShim) && exists.test(candidate)) return candidate;
        }
        return "git";
    }

    /** Upstream {@code gitExecutable = lazy(() => resolveGitExecutable(process.platform, ...which("git")))}. */
    public static final Supplier<String> gitExecutable = Lazy.lazy(() -> {
        String platform = currentPlatform();
        return resolveGitExecutable(
                platform,
                platform.equals("win32") || platform.equals("darwin") ? Which.which("git") : null);
    });

    static String currentPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.startsWith("windows")) return "win32";
        if (os.startsWith("mac") || os.startsWith("darwin")) return "darwin";
        return "linux";
    }
}
