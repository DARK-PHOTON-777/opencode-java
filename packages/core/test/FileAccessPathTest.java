package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import opencode.core.FileAccess.Location;
import opencode.core.FileAccess.Target;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/file-access-path.test.ts: lexical resolution, symlinks, the external boundary and tilde expansion.
 * The files are the disk-backed {@link SearchFiles}; permission requests go to a fake that allows everything.
 */
final class FileAccessPathTest {
    static String slash(String file) {
        return file.replace('\\', '/');
    }

    static FileAccess.Service access(String directory, String projectDirectory) {
        Permission.Service allow = new FileAccessTest.Recording(null);
        return new FileAccess.Live(new SearchFiles(), new Location(directory, projectDirectory), allow);
    }

    static FileAccess.Service access(String directory) {
        return access(directory, directory);
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    @Test
    @DisplayName("FileAccess.resolve > resolves an active relative existing file target")
    void resolvesExistingRelative() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Path target = dir.path.resolve("hello.txt");
            Files.writeString(target, "hello");
            Target resolved = T.run(access(dir.str()).resolve("hello.txt", null));
            expect(resolved.absolute()).toBe(target.toString());
            expect(resolved.resource()).toBe("hello.txt");
            expect(resolved.externalDirectory()).toBeNull();
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > resolves an active relative prospective file target")
    void resolvesProspectiveRelative() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Files.createDirectories(dir.path.resolve("src"));
            Target resolved = T.run(access(dir.str()).resolve(Path.of("src", "new.txt").toString(), null));
            expect(resolved.absolute()).toBe(dir.path.resolve("src/new.txt").toString());
            expect(resolved.resource()).toBe("src/new.txt");
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > requires external-directory authorization for a relative lexical escape")
    void requiresExternalForEscape() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Target target = T.run(access(dir.str()).resolve("../outside.txt", null));
            Path root = dir.path.getParent();
            expect(target.absolute()).toBe(root.resolve("outside.txt").toString());
            expect(target.resource()).toBe(slash(root.resolve("outside.txt").toString()));
            expect(target.externalDirectory().directory()).toBe(root.toString());
            expect(target.externalDirectory().resource()).toBe(slash(root.resolve("*").toString()));
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > allows a relative path outside the Location but inside the project worktree")
    void allowsRelativeInsideWorktree() throws IOException {
        try (Tmp.Dir dir = Tmp.dir()) {
            Path active = dir.path.resolve("packages/opencode");
            Files.createDirectories(active);
            Target target = T.run(access(active.toString(), dir.str()).resolve("../../README.md", null));
            expect(target.absolute()).toBe(dir.path.resolve("README.md").toString());
            expect(target.resource()).toBe("../../README.md");
            expect(target.externalDirectory()).toBeNull();
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > does not treat a filesystem-root project sentinel as an internal boundary")
    void filesystemRootSentinel() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Target target = T.run(access(dir.str(), "/").resolve("../outside.txt", null));
            expect(target.externalDirectory()).not.toBeNull();
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > resolves a prospective target below an external symlink lexically")
    void prospectiveBelowExternalSymlink() throws IOException {
        Assumptions.assumeFalse(isWindows());
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            Files.createSymbolicLink(dir.path.resolve("escape"), outside.path);
            Target target = T.run(access(dir.str()).resolve(Path.of("escape", "new.txt").toString(), null));
            expect(target.absolute()).toBe(dir.path.resolve("escape/new.txt").toString());
            expect(target.resource()).toBe("escape/new.txt");
            expect(target.externalDirectory()).toBeNull();
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > follows an in-location symlink using ordinary filesystem semantics")
    void followsInLocationSymlink() throws IOException {
        Assumptions.assumeFalse(isWindows());
        try (Tmp.Dir dir = Tmp.dir()) {
            Files.createDirectories(dir.path.resolve("actual"));
            Files.createSymbolicLink(dir.path.resolve("linked"), dir.path.resolve("actual"));
            Target target = T.run(access(dir.str()).resolve("linked/new.txt", null));
            expect(target.absolute()).toBe(dir.path.resolve("linked/new.txt").toString());
            expect(target.resource()).toBe("linked/new.txt");
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > accepts an explicit absolute in-location target without external approval")
    void explicitAbsoluteInLocation() {
        try (Tmp.Dir dir = Tmp.dir()) {
            String targetPath = dir.path.resolve("new.txt").toString();
            Target target = T.run(access(dir.str()).resolve(targetPath, null));
            expect(target.absolute()).toBe(targetPath);
            expect(target.resource()).toBe("new.txt");
            expect(target.externalDirectory()).toBeNull();
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > requires external-directory authorization for an explicit external absolute target")
    void explicitExternalAbsolute() {
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            Path targetPath = outside.path.resolve("new.txt");
            Target target = T.run(access(dir.str()).resolve(targetPath.toString(), null));
            expect(target.absolute()).toBe(targetPath.toString());
            expect(target.resource()).toBe(slash(targetPath.toString()));
            expect(target.externalDirectory().directory()).toBe(outside.str());
            expect(target.externalDirectory().resource()).toBe(slash(outside.path.resolve("*").toString()));
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > resolves an existing external file target")
    void existingExternalFile() throws IOException {
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            String targetPath = outside.path.resolve("existing.txt").toString();
            Files.writeString(Path.of(targetPath), "existing");
            Target target = T.run(access(dir.str()).resolve(targetPath, null));
            expect(target.absolute()).toBe(targetPath);
            expect(target.externalDirectory().directory()).toBe(outside.str());
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > uses an explicit file kind without treating an existing directory as the target boundary")
    void explicitFileKind() {
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            Target target = T.run(access(dir.str()).resolve(outside.str(), "file"));
            expect(target.externalDirectory().directory()).toBe(outside.path.getParent().toString());
            expect(target.externalDirectory().resource()).toBe(slash(outside.path.getParent().resolve("*").toString()));
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > authorizes prospective external descendants at their lexical parent")
    void prospectiveExternalDescendants() {
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            Path targetPath = outside.path.resolve("new/nested/file.txt");
            Target target = T.run(access(dir.str()).resolve(targetPath.toString(), null));
            Path parent = targetPath.getParent();
            expect(target.externalDirectory().directory()).toBe(parent.toString());
            expect(target.externalDirectory().resource()).toBe(slash(parent.resolve("*").toString()));
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > saves external approval at the enclosing repository on the host filesystem")
    void savesAtEnclosingRepository() throws IOException {
        try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
            Files.createDirectories(outside.path.resolve(".git"));
            Path src = outside.path.resolve("src");
            Files.createDirectories(src);
            Target target = T.run(access(dir.str()).resolve(src.toString(), null));
            expect(target.externalDirectory().directory()).toBe(src.toString());
            expect(target.externalDirectory().save()).toBe(slash(outside.path.resolve("*").toString()));
        }
    }

    @Test
    @Disabled("needs: Environment.makeMemoryDriver (an in-memory backend with driver-level symlinks), not ported; "
            + "the repository rule is covered on the host filesystem by 'saves external approval at the enclosing repository'")
    @DisplayName("FileAccess.resolve > stats and finds the repository through the Location's Environment driver")
    void memoryDriverRepository() {}

    @Test
    @DisplayName("FileAccess.resolvePath > expands a leading tilde against the home directory")
    void expandsTilde() {
        String home = Path.of("/Users/aiden").toAbsolutePath().normalize().toString();
        expect(FileAccess.resolvePath("/project", "~", home)).toBe(home);
        expect(FileAccess.resolvePath("/project", "~/notes.md", home)).toBe(Path.of(home, "notes.md").toString());
        expect(FileAccess.resolvePath("/project", "~draft.md", home)).toBe(Path.of("/project", "~draft.md").toString());
        expect(FileAccess.resolvePath("/project", "~\\notes.md", home)).toBe(
                isWindows() ? Path.of(home, "notes.md").toString() : Path.of("/project", "~\\notes.md").toString());
    }

    @Test
    @DisplayName("FileAccess.resolvePath > normalizes Windows shell drive path /c/Users/aiden/notes.md before resolution")
    void normalizesWindowsShellPath() {
        expect(FileAccess.resolvePath("/project", "/c/Users/aiden/notes.md"))
                .toBe(isWindows() ? Path.of("C:/Users/aiden/notes.md").toAbsolutePath().toString() : "/c/Users/aiden/notes.md");
    }

    @Test
    @DisplayName("FileAccess.resolvePath > normalizes Windows shell drive path /C:/Users/aiden/notes.md before resolution")
    void normalizesWindowsDrivePath() {
        expect(FileAccess.resolvePath("/project", "/C:/Users/aiden/notes.md"))
                .toBe(isWindows() ? Path.of("C:/Users/aiden/notes.md").toAbsolutePath().toString() : "/C:/Users/aiden/notes.md");
    }

    @Test
    @DisplayName("FileAccess.resolvePath > normalizes Windows shell drive path /cygdrive/c/Users/aiden/notes.md before resolution")
    void normalizesCygdrivePath() {
        expect(FileAccess.resolvePath("/project", "/cygdrive/c/Users/aiden/notes.md"))
                .toBe(isWindows() ? Path.of("C:/Users/aiden/notes.md").toAbsolutePath().toString() : "/cygdrive/c/Users/aiden/notes.md");
    }

    @Test
    @DisplayName("FileAccess.resolvePath > normalizes Windows shell drive path /mnt/c/Users/aiden/notes.md before resolution")
    void normalizesMntPath() {
        expect(FileAccess.resolvePath("/project", "/mnt/c/Users/aiden/notes.md"))
                .toBe(isWindows() ? Path.of("C:/Users/aiden/notes.md").toAbsolutePath().toString() : "/mnt/c/Users/aiden/notes.md");
    }

    @Test
    @DisplayName("FileAccess.resolve > resolves a tilde path as an external home target")
    void tildeExternalHome() {
        try (Tmp.Dir dir = Tmp.dir()) {
            String home = System.getProperty("user.home");
            Target target = T.run(access(dir.str()).resolve("~/notes.md", null));
            String absolute = Path.of(home, "notes.md").toString();
            expect(target.absolute()).toBe(absolute);
            expect(target.resource()).toBe(slash(absolute));
            expect(target.externalDirectory().directory()).toBe(home);
            expect(target.externalDirectory().resource()).toBe(slash(Path.of(home, "*").toString()));
        }
    }

    @Test
    @DisplayName("FileAccess.resolve > treats a tilde path as in-location when the location is home")
    void tildeInHome() {
        String home = System.getProperty("user.home");
        Target target = T.run(access(home).resolve("~/notes.md", null));
        expect(target.absolute()).toBe(Path.of(home, "notes.md").toString());
        expect(target.resource()).toBe("notes.md");
        expect(target.externalDirectory()).toBeNull();
    }
}
