package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import opencode.core.ripgrep.Binary;
import opencode.core.tool.plugin.Grep;
import opencode.schema.Filesystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Port of core/test/ripgrep.test.ts. Upstream runs a ripgrep binary through the environment spawner; here
 * {@link Ripgrep.Live} searches the files backend in process ({@link SearchFiles}). {@code git init} is replaced by
 * creating a {@code .git} directory, which is all ripgrep checks for. Upstream {@code describe} names are kept as
 * {@link DisplayName}s; the loop cases are {@link TestFactory} tests, one per upstream runtime test.
 */
@DisplayName("Ripgrep")
public final class RipgrepTest {

    static final Ripgrep.Service RG = new Ripgrep.Live();

    static FileAccess.Environment environment() {
        return new FileAccess.Environment(new SearchFiles());
    }

    static List<String> paths(List<Filesystem.Entry> entries) {
        return entries.stream().map(entry -> entry.path()).toList();
    }

    static List<String> matchPaths(List<Filesystem.Match> matches) {
        return matches.stream().map(match -> match.entry().path()).toList();
    }

    @Test
    @DisplayName("keeps matching files when an ignore glob is malformed and a symlink is broken")
    void keepsMatchingFilesWhenAnIgnoreGlobIsMalformedAndASymlinkIsBroken() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("visible.ts", "needle\n");
            tmp.write(".ignore", "[z-a]\n");
            Files.createSymbolicLink(tmp.path.resolve("broken"), Path.of("missing"));
            List<Filesystem.Entry> files = Eff.await(RG.glob(
                    new Ripgrep.GlobInput(environment(), tmp.str(), "*.ts", 10, null, true)));
            expect(paths(files)).toEqual(List.of("visible.ts"));
            return null;
        });
    }

    @TestFactory
    @DisplayName("glob honors hidden before limit")
    Stream<DynamicTest> globHonorsHiddenBeforeLimit() {
        List<Object[]> cases = new java.util.ArrayList<>();
        cases.add(new Object[] {null, 1});
        cases.add(new Object[] {false, 1});
        cases.add(new Object[] {true, 10});
        return cases.stream().map(c -> {
            Boolean hidden = (Boolean) c[0];
            int limit = (Integer) c[1];
            String label = hidden == null ? "undefined" : hidden.toString();
            return DynamicTest.dynamicTest("glob honors hidden=" + label + " before limit=" + limit, () ->
                    T.live(() -> {
                        Tmp.Dir tmp = Tmp.dir();
                        for (String file : List.of("src/visible.ts", ".hidden.ts", "src/.hidden.ts",
                                ".hidden/nested.ts", ".git/config.ts")) {
                            tmp.write(file, "needle\n");
                        }
                        List<Filesystem.Entry> files = Eff.await(RG.glob(new Ripgrep.GlobInput(environment(),
                                tmp.str(), "**/*.ts", limit, hidden, null)));
                        List<String> expected = Boolean.TRUE.equals(hidden)
                                ? List.of(".hidden.ts", ".hidden/nested.ts", "src/.hidden.ts", "src/visible.ts")
                                : List.of("src/visible.ts");
                        expect(paths(files).stream().sorted().toList()).toEqual(expected);
                        return null;
                    }));
        });
    }

    @Test
    @DisplayName("greps files with include filtering")
    void grepsFilesWithIncludeFiltering() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("src/match.ts", "needle\n");
            tmp.write("src/skip.txt", "needle\n");
            List<Filesystem.Match> result = Eff.await(RG.grep(new Ripgrep.GrepInput(environment(), tmp.str(), "needle",
                    null, "*.ts", null, null, 10)));
            expect(result).toHaveLength(1);
            expect(result.get(0).entry().path()).toBe("src/match.ts");
            expect(result.get(0).submatches().get(0).text()).toBe("needle");
            return null;
        });
    }

    @Test
    @DisplayName("greps lines that are not valid UTF-8")
    void grepsLinesThatAreNotValidUtf8() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("utf8.txt", "needle\n");
            Files.write(tmp.path.resolve("latin1.txt"), "needle café\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            List<Filesystem.Match> result = Eff.await(RG.grep(new Ripgrep.GrepInput(environment(), tmp.str(), "needle",
                    null, null, null, null, 10)));
            List<List<String>> rows = result.stream()
                    .map(match -> List.of(match.entry().path(), match.text(), match.submatches().get(0).text()))
                    .toList();
            expect(rows).toEqual(List.of(
                    List.of("latin1.txt", "needle caf�\n", "needle"),
                    List.of("utf8.txt", "needle\n", "needle")));
            return null;
        });
    }

    @Test
    @DisplayName("keeps ignored files out of catch-all find results")
    void keepsIgnoredFilesOutOfCatchAllFindResults() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            // ripgrep only checks for a .git entry, so creating the directory stands in for `git init -q`.
            Files.createDirectories(tmp.path.resolve(".git"));
            tmp.write("node_modules/pkg/index.js", "ignored\n");
            tmp.write(".gitignore", "node_modules/\n");
            tmp.write("src/index.js", "included\n");
            List<String> files = paths(Eff.await(RG.find(new Ripgrep.FindInput(environment(), tmp.str(), "*", 10,
                    null, null, null, null))));
            expect(files).toContain("src/index.js");
            expect(files).not.toContain("node_modules/pkg/index.js");
            return null;
        });
    }

    @Test
    @DisplayName("never includes git metadata")
    void neverIncludesGitMetadata() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write(".opencode/config", "needle\n");
            tmp.write(".git/config", "needle\n");
            FileAccess.Environment environment = environment();

            List<String> files = paths(Eff.await(RG.find(new Ripgrep.FindInput(environment, tmp.str(), "**/*", 10,
                    null, null, null, null))));
            expect(files).toContain(".opencode/config");
            expect(files).not.toContain(".git/config");

            List<String> observed = new java.util.ArrayList<>();
            List<Filesystem.Entry> limited = Eff.await(RG.find(new Ripgrep.FindInput(environment, tmp.str(), "**/*", 1,
                    null, null, null, entry -> effect4j.Effect.<Void, Object>sync(() -> {
                        observed.add(entry.path());
                        return null;
                    }))));
            expect(observed).toEqual(paths(limited));

            List<Filesystem.Match> matches = Eff.await(RG.grep(new Ripgrep.GrepInput(environment, tmp.str(), "needle",
                    null, "config", null, null, 10)));
            expect(matchPaths(matches)).toContain(".opencode/config");
            expect(matchPaths(matches)).not.toContain(".git/config");
            return null;
        });
    }

    @Test
    @DisplayName("excludes protected directory trees from catch-all find results")
    void excludesProtectedDirectoryTreesFromCatchAllFindResults() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("Pictures/private.jpg", "private\n");
            tmp.write("visible.txt", "visible\n");
            List<String> files = paths(Eff.await(RG.find(new Ripgrep.FindInput(environment(), tmp.str(), "*", 10,
                    List.of("Pictures/**"), null, null, null))));
            expect(files).toContain("visible.txt");
            expect(files).not.toContain("Pictures/private.jpg");
            return null;
        });
    }

    @Test
    @DisplayName("returns a bounded preview for matches on oversized lines")
    void returnsABoundedPreviewForMatchesOnOversizedLines() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("generated.ts", "Cloudflare" + "x".repeat(70 * 1024) + "\n" + "y".repeat(35 * 1024)
                    + "Cloudflare" + "y".repeat(35 * 1024) + "Cloudflare\n" + "z".repeat(35 * 1024) + "Cloudflare\n");
            List<Filesystem.Match> matches = Eff.await(RG.grep(new Ripgrep.GrepInput(environment(), tmp.str(),
                    "Cloudflare", null, null, null, null, 10)));

            expect(matches).toHaveLength(3);
            expect(matches.get(0).entry().path()).toBe("generated.ts");
            expect(matches.get(0).text()).toBe("Cloudflare" + "x".repeat(1_990) + "...");
            expect(matches.get(0).submatches()).toEqual(List.of(new Filesystem.Submatch("Cloudflare", 0, 10)));
            expect(matches.get(1).text()).toBe("..." + "y".repeat(1_000) + "Cloudflare" + "y".repeat(990) + "...");
            expect(matches.get(2).text()).toBe("..." + "z".repeat(1_989) + "Cloudflare\n");
            expect(Grep.toModelContent(matches, false)).toContain(
                    "  Line 2 (2 matches, showing the first): ..." + "y".repeat(1_000) + "Cloudflare");

            // Output stops at whole matches once it would pass the tool output byte limit.
            String capped = Grep.toModelContent(Collections.nCopies(100, matches.get(1)), false);
            expect(Ripgrep.utf8Length(capped)).toBeLessThanOrEqual(50 * 1024);
            expect(capped).toEndWith(
                    "(Results are truncated: showing first 24 results. Consider using a more specific path or pattern.)");
            return null;
        });
    }

    @Test
    @DisplayName("cuts oversized line previews on whole characters")
    void cutsOversizedLinePreviewsOnWholeCharacters() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("emoji.txt", "x".repeat(1_999) + "😀" + "x".repeat(999) + "tail" + "x".repeat(2_000)
                    + "\n" + "x".repeat(2_000) + "tail" + "x".repeat(995) + "😀" + "x".repeat(2_000) + "\n");
            List<Filesystem.Match> matches = Eff.await(RG.grep(new Ripgrep.GrepInput(environment(), tmp.str(), "tail",
                    null, null, null, null, 10)));
            List<String> texts = matches.stream().map(match -> match.text()).toList();
            expect(texts).toEqual(List.of(
                    "..." + "x".repeat(999) + "tail" + "x".repeat(997) + "...",
                    "..." + "x".repeat(1_000) + "tail" + "x".repeat(995) + "..."));
            return null;
        });
    }

    /** Upstream {@code describe("RipgrepBinary.verify")}. */
    @Nested
    @DisplayName("RipgrepBinary.verify")
    class RipgrepBinaryVerify {
        final byte[] bytes = "ripgrep archive".getBytes(StandardCharsets.UTF_8);

        String hash() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException error) {
                throw new IllegalStateException(error);
            }
        }

        @Test
        @DisplayName("accepts a download matching the pinned hash")
        void acceptsADownloadMatchingThePinnedHash() {
            expect(() -> Binary.verify(bytes, "ripgrep.tar.gz", hash())).not.toThrow();
        }

        @Test
        @DisplayName("refuses a download whose hash does not match")
        void refusesADownloadWhoseHashDoesNotMatch() {
            expect(() -> Binary.verify(bytes, "ripgrep.tar.gz", "0".repeat(64)))
                    .toThrow("ripgrep download ripgrep.tar.gz failed SHA-256 verification");
        }
    }
}
