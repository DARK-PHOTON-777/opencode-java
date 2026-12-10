package opencode.core.util;

import static effect4j.test.Expect.*;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/util/git-executable.test.ts ("Git executable"). */
class GitExecutableTest {
    @Test
    @DisplayName("uses an absolute executable on Windows")
    void absoluteOnWindows() {
        expect(GitExecutable.resolveGitExecutable("win32", "bin/git.exe"))
                .toBe(Path.of("bin/git.exe").toAbsolutePath().normalize().toString());
    }

    @Test
    @DisplayName("uses a non-shim PATH executable on macOS without probing developer directories")
    void nonShimNoProbe() {
        int[] calls = {0};
        String resolved = GitExecutable.resolveGitExecutable("darwin", "/opt/homebrew/bin/git",
                new GitExecutable.Options(List.of("/Library/Developer/CommandLineTools"), f -> {
                    calls[0] += 1;
                    return true;
                }));
        expect(resolved).toBe("/opt/homebrew/bin/git");
        expect(calls[0]).toBe(0);
    }

    @Test
    @DisplayName("resolves the Apple shim on macOS from developer directories")
    void resolvesShim() {
        String resolved = GitExecutable.resolveGitExecutable("darwin", "/usr/bin/git",
                new GitExecutable.Options(
                        List.of("/Applications/Xcode.app/Contents/Developer", "/Library/Developer/CommandLineTools"),
                        f -> f.equals("/Library/Developer/CommandLineTools/usr/bin/git")));
        expect(resolved).toBe("/Library/Developer/CommandLineTools/usr/bin/git");
    }

    @Test
    @DisplayName("falls back to PATH lookup on macOS when no developer tools exist or candidate is invalid")
    void fallsBack() {
        expect(GitExecutable.resolveGitExecutable("darwin", "/usr/bin/git",
                new GitExecutable.Options(
                        List.of("/Applications/Xcode.app/Contents/Developer", "/Library/Developer/CommandLineTools"),
                        f -> false))).toBe("git");
        expect(GitExecutable.resolveGitExecutable("darwin", "/usr/bin/git",
                new GitExecutable.Options(List.of("relative/dir"), f -> true))).toBe("git");
        expect(GitExecutable.resolveGitExecutable("darwin", "/usr/bin/git",
                new GitExecutable.Options(List.of("/"), f -> true))).toBe("git");
        expect(GitExecutable.resolveGitExecutable("darwin", null,
                new GitExecutable.Options(List.of("/Library/Developer/CommandLineTools"), f -> true))).toBe("git");
    }

    @Test
    @DisplayName("orders macOS developer directory candidates by DEVELOPER_DIR then xcode-select link")
    void ordersDeveloperDirs() {
        expect(GitExecutable.darwinDeveloperDirs("/Custom/Developer", l -> "/Library/Developer/CommandLineTools"))
                .toEqual(List.of("/Custom/Developer"));
        expect(GitExecutable.darwinDeveloperDirs("", l -> "/Applications/Xcode-beta.app/Contents/Developer"))
                .toEqual(List.of(
                        "/Applications/Xcode-beta.app/Contents/Developer",
                        "/Applications/Xcode.app/Contents/Developer",
                        "/Library/Developer/CommandLineTools"));
        expect(GitExecutable.darwinDeveloperDirs(null, l -> null)).toEqual(
                List.of("/Applications/Xcode.app/Contents/Developer", "/Library/Developer/CommandLineTools"));
    }

    @Test
    @DisplayName("leaves lookup to the process on Linux")
    void linuxLookup() {
        expect(GitExecutable.resolveGitExecutable("linux", "/usr/bin/git")).toBe("git");
    }

    @Test
    @DisplayName("falls back to PATH lookup when Git is unresolved")
    void unresolved() {
        expect(GitExecutable.resolveGitExecutable("win32", null)).toBe("git");
    }
}
