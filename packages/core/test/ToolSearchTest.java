package opencode.core;

import static effect4j.test.Expect.arrayContaining;
import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import opencode.core.tool.Runtime;
import opencode.core.tool.Search;
import opencode.core.tool.plugin.Glob;
import opencode.core.tool.plugin.Grep;
import opencode.schema.Filesystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Port of core/test/tool-search.test.ts (the glob and grep leaves). Upstream runs each call through the tool registry;
 * here {@link #search} calls the leaf's {@code execute} and {@link #settle} shapes the result like upstream's
 * {@code executeTool} ({@code status: completed | error}). The file access, permission and files backend are the
 * {@link Fixture}. The loop cases are {@link TestFactory} tests, one per upstream runtime test.
 */
@DisplayName("search tools")
public final class ToolSearchTest {

    static final String SESSION = "ses_search_tool_test";

    static final FileAccess.Invocation INVOCATION = new FileAccess.Invocation(SESSION, "call");

    /** A settled call, shaped like upstream's {@code executeTool} result. */
    public record Settled(String status, Object output, String content, Map<String, Object> metadata, String errorType,
            String errorMessage) {
        /** The upstream object shape, for {@code toEqual} and {@code toMatchObject}. */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            if (status.equals("completed")) {
                map.put("status", "completed");
                map.put("output", output);
                map.put("content", List.of(Map.of("type", "text", "text", content)));
                map.put("metadata", metadata);
            } else {
                map.put("status", "error");
                map.put("error", Map.of("type", errorType, "message", errorMessage));
            }
            return map;
        }
    }

    /**
     * Upstream {@code executeTool}: runs a search leaf and settles it. A permission settlement is
     * {@code permission.rejected}; any other failure is {@code tool.execution}.
     */
    public static Settled settle(Effect<Search.Result, Object> effect) {
        Exit<Search.Result, Object> exit = T.exit(effect);
        return switch (exit) {
            case Exit.Success<Search.Result, Object> success -> new Settled("completed", success.value().output(),
                    success.value().content(), success.value().metadata(), null, null);
            case Exit.Failure<Search.Result, Object> failure -> {
                Runtime.Failure settled = Runtime.settleError(failure.error());
                String type = Runtime.findSettlement(failure.error()) != null ? "permission.rejected" : "tool.execution";
                yield new Settled("error", null, null, null, type, settled.message());
            }
            case Exit.Die<Search.Result, Object> die -> throw new AssertionError(die.defect());
        };
    }

    /** Upstream {@code executeTool} for {@code glob} or {@code grep} with the given input object. */
    static Settled search(Fixture fixture, String name, Map<String, Object> input) {
        return settle(name.equals("glob")
                ? Glob.execute(fixture.ripgrep, fixture.base.toString(), fixture, fixture, Glob.Input.from(input),
                        INVOCATION)
                : Grep.execute(fixture.ripgrep, fixture.base.toString(), fixture, fixture,
                        () -> null, Grep.Input.from(input), INVOCATION));
    }

    /** A map literal that allows null values (upstream {@code undefined} fields are absent keys). */
    static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            if (keysAndValues[i + 1] != null) map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** Upstream {@code withTools(directory)}: the file access, permission and files services for one Location. */
    public static final class Fixture implements FileAccess.Service, Permission.Service {
        public final Path base;
        public final SearchFiles files = new SearchFiles();
        public final Ripgrep.Service ripgrep = new Ripgrep.Live();
        public final List<Permission.AssertInput> assertions = new ArrayList<>();

        public Fixture(Path base) throws IOException {
            this.base = base.toRealPath();
        }

        /** Resolves a path: relative to the base, parents realpath'd, a final symlink left in place. */
        public FileAccess.Target target(String path) throws IOException {
            Path raw = Paths.get(path);
            Path abs = (raw.isAbsolute() ? raw : base.resolve(raw)).normalize();
            Path parent = abs.getParent();
            Deque<Path> missing = new ArrayDeque<>();
            Path existing = parent;
            while (existing != null && !Files.exists(existing)) {
                missing.addFirst(existing.getFileName());
                existing = existing.getParent();
            }
            Path real = existing.toRealPath();
            for (Path name : missing) real = real.resolve(name);
            Path absolute = real.resolve(abs.getFileName());
            String resource = absolute.startsWith(base)
                    ? base.relativize(absolute).toString().replace('\\', '/')
                    : absolute.toString().replace('\\', '/');
            return new FileAccess.Target(absolute.toString(), resource, new FileAccess.Environment(files));
        }

        @Override
        public Effect<FileAccess.Target, Object> resolve(String path, String kind) {
            return SearchFiles.io(() -> target(path));
        }

        @Override
        public Effect<FileAccess.Target, Object> locate(String path) {
            return resolve(path, "file");
        }

        /** The nearest ancestor holding a {@code .git} entry, or the directory itself. */
        private static Path projectRoot(Path directory) {
            for (Path current = directory; current != null; current = current.getParent()) {
                if (Files.exists(current.resolve(".git"))) return current;
            }
            return directory;
        }

        @Override
        public Effect<Void, Object> authorizeExternal(List<FileAccess.Target> targets, FileAccess.Invocation context) {
            return Eff.gen(() -> {
                for (FileAccess.Target target : targets) {
                    Path absolute = Path.of(target.absolute());
                    if (absolute.startsWith(base)) continue;
                    // A directory is its own approval scope; a file's scope is the directory holding it.
                    Path directory = Files.isDirectory(absolute) ? absolute : absolute.getParent();
                    Eff.await(assertPermission(Permission.request(context, "external_directory",
                            List.of(directory.resolve("*").toString().replace('\\', '/')),
                            List.of(projectRoot(directory).resolve("*").toString().replace('\\', '/')), null)));
                }
                return null;
            });
        }

        @Override
        public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
            return Effect.suspend(() -> {
                assertions.add(input);
                return Effect.succeed(null);
            });
        }

        @Override
        public Effect<Boolean, Object> allows(Permission.AssertInput input) {
            return Effect.succeed(false);
        }
    }

    /** Runs {@code body} with a fixture rooted at {@code directory}. */
    static Fixture fixture(Path directory) throws IOException {
        return new Fixture(directory);
    }

    static List<String> paths(Object output) {
        List<String> paths = new ArrayList<>();
        for (Object item : (List<?>) output) {
            if (item instanceof Filesystem.Entry entry) paths.add(entry.path());
            else if (item instanceof Filesystem.Match match) paths.add(match.entry().path());
        }
        return paths;
    }

    static String notice(long shown) {
        return "(Results are truncated: showing first " + shown
                + " results. Consider using a more specific path or pattern.)";
    }

    @TestFactory
    @DisplayName("distinguishes a malformed filename glob from an empty search")
    Stream<DynamicTest> distinguishesAMalformedFilenameGlobFromAnEmptySearch() {
        return Stream.of("glob", "grep").map(name -> DynamicTest.dynamicTest(
                name + " distinguishes a malformed filename glob from an empty search", () -> T.live(() -> {
                    Tmp.Dir tmp = Tmp.dir();
                    tmp.write("visible.ts", "needle\n");
                    Fixture fixture = fixture(tmp.path);
                    Settled none = search(fixture, name, name.equals("glob")
                            ? map("pattern", "*.txt")
                            : map("pattern", "needle", "include", "*.txt"));
                    expect(none.toMap()).toMatchObject(Map.of("status", "completed", "output", List.of()));
                    Settled bad = search(fixture, name, name.equals("glob")
                            ? map("pattern", "[")
                            : map("pattern", "needle", "include", "["));
                    expect(bad.toMap()).toMatchObject(Map.of("status", "error", "error", Map.of(
                            "type", "tool.execution",
                            "message", "Invalid glob in " + (name.equals("glob") ? "pattern" : "include")
                                    + " '[': unclosed character class; missing ']'")));
                    return null;
                })));
    }

    @TestFactory
    @DisplayName("glob honors hidden before limit")
    Stream<DynamicTest> globHonorsHiddenBeforeLimit() {
        List<Object[]> cases = List.of(new Object[] {null, 1}, new Object[] {false, 1}, new Object[] {true, 10});
        return cases.stream().map(c -> {
            Boolean hidden = (Boolean) c[0];
            int limit = (Integer) c[1];
            String label = hidden == null ? "undefined" : hidden.toString();
            return DynamicTest.dynamicTest("glob honors hidden=" + label + " before limit=" + limit, () -> T.live(() -> {
                Tmp.Dir tmp = Tmp.dir();
                for (String file : List.of("src/visible.ts", ".hidden.ts", "src/.hidden.ts", ".hidden/nested.ts",
                        ".git/config.ts")) {
                    tmp.write(file, "needle\n");
                }
                Fixture fixture = fixture(tmp.path);
                Settled result = search(fixture, "glob", map("pattern", "**/*.ts", "limit", limit, "hidden", hidden));
                List<String> expected = Boolean.TRUE.equals(hidden)
                        ? List.of(".hidden.ts", ".hidden/nested.ts", "src/.hidden.ts", "src/visible.ts")
                        : List.of("src/visible.ts");

                expect(result.status()).toBe("completed");
                List<Filesystem.Entry> output = castEntries(result.output());
                expect(output).toHaveLength(expected.size());
                List<Object> wanted = new ArrayList<>();
                for (String file : expected) wanted.add(new Filesystem.Entry(file, "file"));
                expect(output).toEqual(arrayContaining(wanted.toArray()));
                expect(result.metadata()).toEqual(Map.of("count", expected.size(), "truncated", false));
                expect(result.toMap().get("content")).toHaveLength(1);
                List<String> lines = new ArrayList<>(List.of(result.content().split("\n")));
                lines.sort(null);
                List<String> absolute = new ArrayList<>();
                for (String file : expected) absolute.add(tmp.path.resolve(file).toString());
                absolute.sort(null);
                expect(lines).toEqual(absolute);
                return null;
            }));
        });
    }

    @SuppressWarnings("unchecked")
    static List<Filesystem.Entry> castEntries(Object output) {
        return (List<Filesystem.Entry>) output;
    }

    @Test
    @DisplayName("bounds omitted glob and grep limits")
    void boundsOmittedGlobAndGrepLimits() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            for (int index = 0; index <= Search.DEFAULT_SEARCH_LIMIT; index++) {
                tmp.write(index + ".txt", "needle\n");
            }
            Fixture fixture = fixture(tmp.path);
            Settled glob = search(fixture, "glob", map("pattern", "*"));
            Settled grep = search(fixture, "grep", map("pattern", "needle"));

            expect(glob.metadata()).toEqual(Map.of("count", (int) Search.DEFAULT_SEARCH_LIMIT, "truncated", true));
            expect(grep.metadata()).toEqual(Map.of("matches", (int) Search.DEFAULT_SEARCH_LIMIT, "truncated", true));
            expect(glob.content().split("\n", -1)).toHaveLength((int) Search.DEFAULT_SEARCH_LIMIT + 2);
            expect(glob.content()).toEndWith(notice(Search.DEFAULT_SEARCH_LIMIT));
            expect(grep.content()).toStartWith("Found " + Search.DEFAULT_SEARCH_LIMIT + " matches\n");
            expect(grep.content()).toEndWith(notice(Search.DEFAULT_SEARCH_LIMIT));
            return null;
        });
    }

    @Test
    @Disabled("needs: opencode/packages/core/src/tool/runtime.ts (tool argument decoding and the 'Invalid arguments' message)")
    void rejectsAnEmptyGrepPattern() {}

    @Test
    @DisplayName("handles explicit grep file and directory paths")
    void handlesExplicitGrepFileAndDirectoryPaths() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("target.txt", "needle\n");
            tmp.write("other.txt", "needle\n");
            Fixture fixture = fixture(tmp.path);

            Settled file = search(fixture, "grep", map("path", "target.txt", "pattern", "needle"));
            expect(file.status()).toBe("completed");
            List<Filesystem.Match> fileMatches = castMatches(file.output());
            expect(fileMatches).toHaveLength(1);
            expect(fileMatches.get(0).entry().path()).toBe("target.txt");
            expect(fileMatches.get(0).line()).toBe(1);
            expect(fileMatches.get(0).text()).toBe("needle\n");
            expect(file.metadata()).toEqual(Map.of("matches", 1, "truncated", false));

            Settled directory = search(fixture, "grep", map("path", ".", "pattern", "needle"));
            expect(directory.status()).toBe("completed");
            expect(directory.metadata()).toEqual(Map.of("matches", 2, "truncated", false));
            expect(paths(directory.output())).toContain("target.txt");
            expect(paths(directory.output())).toContain("other.txt");
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    static List<Filesystem.Match> castMatches(Object output) {
        return (List<Filesystem.Match>) output;
    }

    @Test
    @DisplayName("reports no grep matches")
    void reportsNoGrepMatches() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("file.txt", "haystack\n");
            Settled result = search(fixture(tmp.path), "grep", map("pattern", "needle"));
            expect(result.toMap()).toMatchObject(Map.of(
                    "status", "completed",
                    "content", List.of(Map.of("type", "text", "text", "No matches found")),
                    "metadata", Map.of("matches", 0, "truncated", false)));
            return null;
        });
    }

    @Test
    @DisplayName("reports invalid grep regex details")
    void reportsInvalidGrepRegexDetails() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Settled result = search(fixture(tmp.path), "grep", map("pattern", "["));
            expect(result.status()).toBe("error");
            expect(result.errorType()).toBe("tool.execution");
            expect(result.errorMessage()).toStartWith("Invalid regex pattern:");
            expect(result.errorMessage()).toContain("unclosed character class");
            return null;
        });
    }

    @Test
    @DisplayName("requires external_directory approval for external grep files and directories")
    void requiresExternalDirectoryApprovalForExternalGrepFilesAndDirectories() throws IOException {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            outside.write("outside.txt", "needle\n");
            Fixture fixture = fixture(active.path);

            Settled directory = search(fixture, "grep", map("path", outside.str(), "pattern", "needle"));
            Settled file = search(fixture, "grep", map("path", outside.path.resolve("outside.txt").toString(),
                    "pattern", "needle"));
            expect(directory.status()).toBe("completed");
            expect(file.status()).toBe("completed");

            List<String> actions = new ArrayList<>();
            for (Permission.AssertInput input : fixture.assertions) actions.add(input.action());
            expect(actions).toEqual(List.of("external_directory", "grep", "external_directory", "grep"));
            String scope = outside.str().replace('\\', '/') + "/*";
            expect(fixture.assertions.get(0).resources()).toEqual(List.of(scope));
            expect(fixture.assertions.get(2).resources()).toEqual(List.of(scope));
            return null;
        });
    }

    @TestFactory
    @DisplayName("reports a missing search path")
    Stream<DynamicTest> reportsAMissingSearchPath() {
        return Stream.of("glob", "grep").map(name -> DynamicTest.dynamicTest(name + " reports a missing search path",
                () -> T.live(() -> {
                    Tmp.Dir tmp = Tmp.dir();
                    Settled result = search(fixture(tmp.path), name, name.equals("glob")
                            ? map("path", "missing", "pattern", "*")
                            : map("path", "missing", "pattern", "needle"));
                    expect(result.toMap()).toEqual(Map.of("status", "error", "error",
                            Map.of("type", "tool.execution", "message", "Search path does not exist: missing")));
                    return null;
                })));
    }

    @Test
    @DisplayName("reports a file used as the glob search path")
    void reportsAFileUsedAsTheGlobSearchPath() throws IOException {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            tmp.write("file.txt", "content\n");
            Settled result = search(fixture(tmp.path), "glob", map("path", "file.txt", "pattern", "*"));
            expect(result.toMap()).toEqual(Map.of("status", "error", "error",
                    Map.of("type", "tool.execution", "message", "Search path is not a directory: file.txt")));
            return null;
        });
    }

    @Test
    @DisplayName("requires external_directory approval for an explicit external glob path")
    void requiresExternalDirectoryApprovalForAnExplicitExternalGlobPath() throws IOException {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            outside.write("outside.txt", "outside\n");
            Fixture fixture = fixture(active.path);
            Settled result = search(fixture, "glob", map("path", outside.str(), "pattern", "*.txt"));

            expect(result.status()).toBe("completed");
            List<String> actions = new ArrayList<>();
            for (Permission.AssertInput input : fixture.assertions) actions.add(input.action());
            expect(actions).toEqual(List.of("external_directory", "glob"));
            expect(fixture.assertions.get(0).resources()).toEqual(List.of(outside.str().replace('\\', '/') + "/*"));
            return null;
        });
    }

    @Test
    @DisplayName("globs through an in-location external symlink without external approval")
    void globsThroughAnInLocationExternalSymlinkWithoutExternalApproval() throws IOException {
        T.live(() -> {
            if (System.getProperty("os.name").toLowerCase().contains("win")) return null;
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            outside.write("outside.txt", "outside\n");
            Files.createSymbolicLink(active.path.resolve("linked"), outside.path);
            Fixture fixture = fixture(active.path);
            Settled result = search(fixture, "glob", map("path", "linked", "pattern", "*.txt"));

            expect(result.status()).toBe("completed");
            List<String> actions = new ArrayList<>();
            for (Permission.AssertInput input : fixture.assertions) actions.add(input.action());
            expect(actions).toEqual(List.of("glob"));
            expect(castEntries(result.output())).toEqual(
                    List.of(new Filesystem.Entry(Paths.get("linked", "outside.txt").toString(), "file")));
            expect(result.content()).toBe(active.path.resolve("linked").resolve("outside.txt").toString());
            return null;
        });
    }
}
