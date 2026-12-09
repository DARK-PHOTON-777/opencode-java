package opencode.core.filesystem;

import java.nio.file.Path;
import java.util.Set;

/** Port of filesystem/protected.ts (namespace Protected). */
public final class Protected {
    private Protected() {}

    private static final Path HOME = Path.of(System.getProperty("user.home"));

    public static boolean isHome(String directory) {
        return Path.of(directory).toAbsolutePath().normalize().equals(HOME.toAbsolutePath().normalize());
    }

    private static final Set<String> DARWIN_HOME = Set.of(
            "Music", "Pictures", "Movies", "Downloads", "Desktop", "Documents", "Public", "Applications", "Library");

    private static final Set<String> WIN32_HOME =
            Set.of("AppData", "Downloads", "Desktop", "Documents", "Pictures", "Music", "Videos", "OneDrive");

    /** Directory basenames to skip when scanning the home directory. */
    public static Set<String> names() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("mac") || os.contains("darwin")) return DARWIN_HOME;
        if (os.contains("win")) return WIN32_HOME;
        return Set.of();
    }
}
