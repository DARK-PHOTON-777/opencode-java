package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import opencode.ai.Tool;
import opencode.core.environment.Files.Files_;
import opencode.core.environment.Files.Range;
import opencode.core.environment.Files.ReadResult;
import opencode.core.tool.ReadFilesystem;
import opencode.core.tool.Runtime;
import opencode.core.tool.plugin.Read;
import opencode.schema.Environment.DirEntry;
import opencode.schema.Environment.FileInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-read.test.ts. The upstream harness builds a Location, a tool registry, the plugin host and the
 * Environment layers; here {@link Read#execute} runs against {@link Harness}, which stands in for the tool runtime,
 * file access (path resolution and approval), permission, skills, session instructions and the files backend. The
 * upstream {@code executeTool} result is {@link #settle}: {@code status: completed | error} with {@code type} as the
 * runtime assigns it.
 */
@DisplayName("ReadTool")
public final class ToolReadTest {

    static final String SESSION = "ses_read_tool_test";
    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";

    private Harness h;

    @BeforeEach
    void setUp() {
        h = Harness.memory("/__cwd__");
        h.seed(h.cwd + "/README.md", "hello");
    }

    // ---- harness --------------------------------------------------------------------------------------------------

    /**
     * The read tool's world for one test: a files backend (memory or real), a probe that records calls and can fail or
     * defect reads, the file-access and permission fakes, and the session-instruction discovery fake.
     */
    static final class Harness {
        final String cwd;
        final Probe probe;
        final List<Permission.AssertInput> assertions = new ArrayList<>();
        boolean allow = true;
        String deniedResource;
        final Read.Deps deps;

        private Harness(String cwd, Files_ base) {
            this.cwd = cwd;
            this.probe = new Probe(base);
            this.deps = new Deps();
        }

        static Harness memory(String cwd) {
            Harness h = new Harness(cwd, new MemoryFiles());
            ((MemoryFiles) h.probe.base).mkdirAll(cwd);
            return h;
        }

        static Harness real(String cwd) {
            return new Harness(cwd, new ToolReadFilesystemTest.LocalFiles());
        }

        void mkdir(String path) {
            Eff.await(probe.base.mkdir(path));
        }

        void seed(String file, String content) {
            Eff.await(probe.base.write(file, content.getBytes(StandardCharsets.UTF_8)));
        }

        void seed(String file, byte[] content) {
            Eff.await(probe.base.write(file, content));
        }

        Map<String, Object> read(String path, Map<String, Object> extra) {
            return settle(execute(path, extra));
        }

        Effect<Read.Result, Object> execute(String path, Map<String, Object> extra) {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("path", path);
            input.putAll(extra);
            return Read.execute(deps, Read.Input.from(input), new FileAccess.Invocation(SESSION, "call"), false);
        }

        /** Upstream {@code readToolPaths}: distinct files read, in first-read order. */
        List<String> readPaths() {
            return new ArrayList<>(new LinkedHashSet<>(probe.reads));
        }

        List<String> listCalls() {
            return new ArrayList<>(probe.lists);
        }

        /** Upstream {@code assertions}, as maps for {@code toMatchObject}. */
        List<Map<String, Object>> assertionMaps() {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Permission.AssertInput input : assertions) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("sessionID", input.sessionID());
                map.put("action", input.action());
                map.put("resources", input.resources());
                if (input.save() != null) map.put("save", input.save());
                out.add(map);
            }
            return out;
        }

        String absolute(String path) {
            String joined = path.startsWith("/") ? path : cwd + "/" + path;
            return Paths.get(joined).normalize().toString();
        }

        boolean inside(String absolute) {
            return absolute.equals(cwd) || absolute.startsWith(cwd + "/");
        }

        String resource(String absolute) {
            if (absolute.equals(cwd)) return ".";
            return inside(absolute) ? absolute.substring(cwd.length() + 1) : absolute;
        }

        FileAccess.Target target(String absolute, String resource) {
            return new FileAccess.Target(absolute, resource, new FileAccess.Environment(probe));
        }

        void assertPermission(String action, List<String> resources, List<String> save) {
            assertions.add(new Permission.AssertInput(SESSION, "call", action, resources, save, null));
            boolean denied = !allow || resources.stream().anyMatch(r -> r.equals(deniedResource));
            if (denied) {
                throw new Eff.Failed(new Permission.BlockedError(List.of(), action, resources));
            }
        }

        boolean allows(String action, List<String> resources) {
            return allow && resources.stream().noneMatch(r -> r.equals(deniedResource));
        }

        /** The file-access fake: resolution relative to the location, external-directory approval, read approval. */
        final class Access implements FileAccess.Service {
            @Override
            public Effect<FileAccess.Target, Object> resolve(String path, String kind) {
                return Effect.sync(() -> {
                    String abs = absolute(path);
                    return target(abs, resource(abs));
                });
            }

            @Override
            public Effect<Void, Object> authorizeExternal(List<FileAccess.Target> targets, FileAccess.Invocation context) {
                throw new UnsupportedOperationException("authorizeExternal: not used by the read tests");
            }

            @Override
            public Effect<FileAccess.Target, Object> locate(String path) {
                throw new UnsupportedOperationException("locate: not used by the read tests");
            }

            @Override
            public Effect<FileAccess.Target, Object> authorizeRead(String path, FileAccess.Invocation context,
                    FileAccess.Target siblingOf) {
                return Effect.suspend(() -> {
                    String abs = absolute(path);
                    // An external file's directory needs its own approval, unless a sibling in it was just approved.
                    if (!inside(abs) && siblingOf == null) {
                        Path dir = Paths.get(abs).getParent();
                        try {
                            assertPermission("external_directory", List.of(dir + "/*"), List.of("*"));
                        } catch (Eff.Failed failed) {
                            return Effect.fail(failed.error());
                        }
                    }
                    String resource = resource(abs);
                    try {
                        assertPermission("read", List.of(resource), List.of("*"));
                    } catch (Eff.Failed failed) {
                        return Effect.fail(failed.error());
                    }
                    return Effect.succeed(target(abs, resource));
                });
            }
        }

        /** The permission fake: records each request, denies on {@code allow} or {@code deniedResource}. */
        final class Perm implements Permission.Service {
            @Override
            public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
                return Effect.suspend(() -> {
                    assertions.add(input);
                    boolean denied = !allow || input.resources().stream().anyMatch(r -> r.equals(deniedResource));
                    return denied
                            ? Effect.fail(new Permission.BlockedError(List.of(), input.action(), input.resources()))
                            : Effect.succeed(null);
                });
            }

            @Override
            public Effect<Boolean, Object> allows(Permission.AssertInput input) {
                return Effect.sync(() -> allow && input.resources().stream().noneMatch(r -> r.equals(deniedResource)));
            }
        }

        /** Upstream session instructions: reads AGENTS.md and CLAUDE.md in the target's folders below the location. */
        final class Instructions implements Read.Instructions {
            @Override
            public Effect<Void, Object> discover(String sessionID, FileAccess.Target target, String workingDirectory,
                    boolean isDirectory, List<String> names) {
                return Effect.suspend(() -> {
                    String dir = isDirectory ? target.absolute() : Paths.get(target.absolute()).getParent().toString();
                    while (dir != null && inside(dir) && !dir.equals(cwd)) {
                        for (String name : names) Eff.await(probe.read(dir + "/" + name, null).exit());
                        dir = Paths.get(dir).getParent() == null ? null : Paths.get(dir).getParent().toString();
                    }
                    return Effect.succeed(null);
                });
            }
        }

        /** The skill service is not ported: no skills are registered, so every {@code skill://} address is unknown. */
        final class Skills implements Read.Skills {
            @Override
            public boolean isUri(String path) {
                return path.startsWith("skill://");
            }

            @Override
            public Address parseAddress(String path) {
                return null;
            }

            @Override
            public String locate(String id) {
                return null;
            }

            @Override
            public String manifest() {
                return "SKILL.md";
            }

            @Override
            public List<String> files(String id) {
                return null;
            }

            @Override
            public Effect<byte[], Object> read(String id, String file) {
                return Effect.fail(new Read.LoadError("unknown skill"));
            }

            @Override
            public Approval approval(String id) {
                return new Approval(List.of(id), List.of(id));
            }
        }

        final class Deps implements Read.Deps {
            final Access access = new Access();
            final Perm permission = new Perm();
            final Skills skills = new Skills();
            final Instructions instructions = new Instructions();

            @Override
            public FileAccess.Service access() {
                return access;
            }

            @Override
            public Permission.Service permission() {
                return permission;
            }

            @Override
            public Read.Skills skills() {
                return skills;
            }

            @Override
            public Read.Instructions instructions() {
                return instructions;
            }

            @Override
            public List<String> instructionFilenames() {
                return List.of("AGENTS.md", "CLAUDE.md");
            }

            @Override
            public String localEnvironmentID() {
                return FileAccess.Environment.LOCAL_ID;
            }

            @Override
            public String workingDirectory() {
                return cwd;
            }

            @Override
            public Files_ memoryFiles() {
                return new MemoryFiles();
            }
        }
    }

    /**
     * The files backend the read tool sees: it records each read and list (absolute paths), and can serve fixed bytes for
     * every read, or fail or defect a read, the way the upstream test's {@code files} does.
     */
    static final class Probe implements Files_ {
        final Files_ base;
        final List<String> reads = new ArrayList<>();
        final List<String> lists = new ArrayList<>();
        byte[] readBytes;
        RuntimeException readDefect;
        TaggedErr readFailure;

        Probe(Files_ base) {
            this.base = base;
        }

        @Override
        public Effect<ReadResult, Object> read(String path, Range range) {
            return Effect.suspend(() -> {
                reads.add(path);
                if (readDefect != null) return Effect.die(readDefect);
                if (readFailure != null) return Effect.fail(readFailure);
                if (readBytes == null) return base.read(path, range);
                byte[] bytes = range == null ? readBytes.clone()
                        : Arrays.copyOfRange(readBytes, (int) Math.min(range.offset(), readBytes.length),
                                (int) Math.min(range.offset() + range.length(), readBytes.length));
                return Effect.succeed(new ReadResult(new FileInfo("file", readBytes.length, 0), bytes));
            });
        }

        @Override
        public Effect<List<DirEntry>, Object> list(String path) {
            return Effect.suspend(() -> {
                lists.add(path);
                return base.list(path);
            });
        }

        @Override
        public Effect<Void, Object> write(String path, byte[] bytes) {
            return base.write(path, bytes);
        }

        @Override
        public Effect<FileInfo, Object> stat(String path) {
            return base.stat(path);
        }

        @Override
        public Effect<Void, Object> remove(String path) {
            return base.remove(path);
        }

        @Override
        public Effect<Void, Object> move(String from, String to) {
            throw new UnsupportedOperationException("move: not used by the read tests");
        }

        @Override
        public Effect<Void, Object> mkdir(String path) {
            return base.mkdir(path);
        }

        @Override
        public Effect<Void, Object> append(String path, byte[] bytes) {
            throw new UnsupportedOperationException("append: not used by the read tests");
        }
    }

    /**
     * An in-memory files backend keyed by absolute path, like upstream's {@code Environment.makeMemoryDriver}. Directories
     * exist once created and when a file lies under them.
     */
    static final class MemoryFiles implements Files_ {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Set<String> dirs = new LinkedHashSet<>();

        void mkdirAll(String path) {
            String p = path;
            while (p != null && !p.isEmpty() && !p.equals("/")) {
                dirs.add(p);
                Path parent = Paths.get(p).getParent();
                p = parent == null ? null : parent.toString();
            }
            dirs.add("/");
        }

        boolean isDir(String path) {
            return dirs.contains(path);
        }

        @Override
        public Effect<ReadResult, Object> read(String path, Range range) {
            return Effect.suspend(() -> {
                byte[] bytes = files.get(path);
                if (bytes == null) {
                    if (isDir(path)) return Effect.fail(wrongKind(path, "directory"));
                    return Effect.fail(notFound(path));
                }
                byte[] out = range == null ? bytes.clone()
                        : Arrays.copyOfRange(bytes, (int) Math.min(range.offset(), bytes.length),
                                (int) Math.min(range.offset() + range.length(), bytes.length));
                return Effect.succeed(new ReadResult(new FileInfo("file", bytes.length, 0), out));
            });
        }

        @Override
        public Effect<List<DirEntry>, Object> list(String path) {
            return Effect.suspend(() -> {
                if (files.containsKey(path)) return Effect.fail(wrongKind(path, "file"));
                if (!isDir(path)) return Effect.fail(notFound(path));
                List<DirEntry> entries = new ArrayList<>();
                for (String file : files.keySet()) {
                    if (parentOf(file).equals(path)) entries.add(new DirEntry(nameOf(file), "file"));
                }
                for (String dir : dirs) {
                    if (!dir.equals("/") && parentOf(dir).equals(path)) entries.add(new DirEntry(nameOf(dir), "directory"));
                }
                return Effect.succeed(entries);
            });
        }

        @Override
        public Effect<Void, Object> write(String path, byte[] bytes) {
            return Effect.sync(() -> {
                mkdirAll(parentOf(path));
                files.put(path, bytes);
                return null;
            });
        }

        @Override
        public Effect<FileInfo, Object> stat(String path) {
            return Effect.suspend(() -> {
                if (files.containsKey(path)) return Effect.succeed(new FileInfo("file", files.get(path).length, 0));
                if (isDir(path)) return Effect.succeed(new FileInfo("directory", 0, 0));
                return Effect.fail(notFound(path));
            });
        }

        @Override
        public Effect<Void, Object> remove(String path) {
            return Effect.sync(() -> {
                files.remove(path);
                dirs.remove(path);
                return null;
            });
        }

        @Override
        public Effect<Void, Object> move(String from, String to) {
            throw new UnsupportedOperationException("move: not used by the read tests");
        }

        @Override
        public Effect<Void, Object> mkdir(String path) {
            return Effect.sync(() -> {
                mkdirAll(path);
                return null;
            });
        }

        @Override
        public Effect<Void, Object> append(String path, byte[] bytes) {
            throw new UnsupportedOperationException("append: not used by the read tests");
        }

        static String parentOf(String path) {
            Path parent = Paths.get(path).getParent();
            return parent == null ? "/" : parent.toString();
        }

        static String nameOf(String path) {
            return Paths.get(path).getFileName().toString();
        }

        static TaggedErr notFound(String path) {
            return new TaggedErr("Environment.NotFound", new Rec(Map.of("path", path)), null);
        }

        static TaggedErr wrongKind(String path, String actual) {
            return new TaggedErr("Environment.WrongKind", new Rec(Map.of("path", path, "actual", actual)), null);
        }
    }

    /**
     * Upstream {@code executeTool}: runs the read and settles it into {@code status: completed | error}. A permission
     * settlement is {@code permission.rejected}; a failure with a cause is {@code unknown}; a bare tool failure is
     * {@code tool.execution}.
     */
    static Map<String, Object> settle(Effect<Read.Result, Object> effect) {
        Exit<Read.Result, Object> exit = T.exit(effect);
        return switch (exit) {
            case Exit.Success<Read.Result, Object> success -> completed(success.value());
            case Exit.Failure<Read.Result, Object> failure -> error(failure.error());
            case Exit.Die<Read.Result, Object> die -> throw new AssertionError(die.defect());
        };
    }

    static Map<String, Object> completed(Read.Result result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("status", "completed");
        map.put("output", result.output());
        map.put("content", content(result.content()));
        map.put("metadata", result.metadata());
        return map;
    }

    static Map<String, Object> error(Object failure) {
        Runtime.Failure settled = Runtime.settleError(failure);
        String type = Runtime.findSettlement(failure) != null ? "permission.rejected"
                : settled.error() != null ? "unknown" : "tool.execution";
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("status", "error");
        map.put("error", Map.of("type", type, "message", settled.message()));
        return map;
    }

    /** The model content as the runtime carries it: a string becomes one text part. */
    static Object content(Object content) {
        if (content instanceof String text) return List.of(Map.of("type", "text", "text", text));
        return content;
    }

    static String messageOf(Map<String, Object> settled) {
        if (!"error".equals(settled.get("status"))) return null;
        return String.valueOf(((Map<?, ?>) settled.get("error")).get("message"));
    }

    static String dataUri(String mime, String base64) {
        return "data:" + mime + ";base64," + base64;
    }

    static String fileUri(String path) {
        return Paths.get(path).toUri().toString();
    }

    static byte[] png() {
        return Base64.getDecoder().decode(PNG);
    }

    // ---- live (real filesystem) helpers ----------------------------------------------------------------------------

    /** Upstream {@code readMissing(directory, file)}: the failure message of a real-filesystem read. */
    static String readMissing(String directory, String file) {
        Harness real = Harness.real(directory);
        return messageOf(real.read(file, Map.of()));
    }

    static void put(String file, String content) {
        Eff.await(new ToolReadFilesystemTest.LocalFiles().write(file, content.getBytes(StandardCharsets.UTF_8)));
    }

    // ---- the tests -------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("registers, authorizes, and reads through the location filesystem")
    void registersAuthorizesAndReadsThroughTheLocationFilesystem() {
        T.live(() -> {
            Tool tool = Read.tool(h.deps, ctx -> new FileAccess.Invocation(SESSION, ctx.id()));
            // Upstream also lists the registry (read, execute) and the deny-rule filtered listing; that needs the tool
            // registry, which is not ported, so only the read definition is checked.
            expect(tool.name()).toBe("read");
            expect(tool.description()).toContain("Each text line is prefixed by its 1-based line number");

            Map<String, Object> execution = h.read("README.md", Map.of());
            expect(execution.get("status")).toBe("completed");
            expect(execution.get("output")).toEqual(Map.of("type", "text", "content", "hello", "offset", 1));
            expect(execution.get("metadata")).toEqual(Map.of("truncated", false));
            expect(execution.get("content")).toEqual(List.of(Map.of("type", "text",
                    "text", "Read file README.md, lines 1-1\n1: hello")));
            expect(h.assertionMaps()).toMatchObject(List.of(Map.of("sessionID", SESSION, "action", "read",
                    "resources", List.of("README.md"), "save", List.of("*"))));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/README.md"));
            expect(h.listCalls()).toEqual(List.of());
            return null;
        });
    }

    @Test
    @Disabled("needs: core/src/tool/runtime.ts")
    @DisplayName("places read in Code Mode with full_codemode unless demoted to direct")
    void placesReadInCodeModeWithFullCodemodeUnlessDemotedToDirect() {
        // Upstream checks the Code Mode catalog and the snapshot with the read tool demoted to direct. The tool registry
        // snapshot and codemode catalog are not ported, so only the two descriptions are checked here.
        expect(Read.description(true)).toBe("Read a file or directory: text, images, and PDFs. An image or PDF is attached "
                + "to the execute result even if the program doesn't return it. A call returns one page, at most 2000 lines "
                + "or 50 KB, and `next` is where the following page starts. Use `Bun.file` to read files without these limits.");
        expect(Read.description(false)).toContain("Each text line is prefixed by its 1-based line number");
    }

    @Test
    @DisplayName("rejects a zero limit before reading")
    void rejectsAZeroLimitBeforeReading() {
        T.live(() -> {
            Map<String, Object> result = h.read("README.md", Map.of("limit", 0));
            expect(result).toMatchObject(Map.of("status", "error",
                    "error", Map.of("message", "Limit must be a positive integer")));
            expect(h.assertions).toEqual(List.of());
            expect(h.readPaths()).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("asks for external_directory approval before reading an external absolute path")
    void asksForExternalDirectoryApprovalBeforeReadingAnExternalAbsolutePath() {
        T.live(() -> {
            String external = "/external-read/notes.txt";
            h.seed(external, "hello");

            expect(h.read(external, Map.of())).toMatchObject(Map.of("status", "completed"));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("sessionID", SESSION, "action", "external_directory", "resources", List.of("/external-read/*")),
                    Map.of("sessionID", SESSION, "action", "read", "resources", List.of(external), "save", List.of("*"))));
            expect(h.readPaths()).toEqual(List.of(external));
            return null;
        });
    }

    @Test
    @DisplayName("returns a small PNG as native media instead of durable base64 text")
    void returnsASmallPNGAsNativeMediaInsteadOfDurableBase64Text() {
        T.live(() -> {
            h.probe.readBytes = png();
            Map<String, Object> execution = h.read("pixel.png", Map.of());
            expect(execution.get("status")).toBe("completed");
            expect(execution.get("output")).toEqual(Map.of("type", "media", "uri",
                    fileUri(h.cwd + "/pixel.png"), "mime", "image/png", "name", "pixel.png"));
            expect(execution.get("content")).toEqual(List.of(
                    Map.of("type", "text", "text", "Image read successfully"),
                    Map.of("type", "file", "uri", dataUri("image/png", PNG), "mime", "image/png", "name", "pixel.png")));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/pixel.png"));

            h.probe.reads.clear();
            Map<String, Object> settled = h.read("pixel.png", Map.of());
            expect(settled.get("status")).toBe("completed");
            expect(settled.get("metadata")).toEqual(Map.of("truncated", false));
            expect(settled.get("content")).toMatchObject(List.of(
                    Map.of("type", "text", "text", "Image read successfully"),
                    Map.of("type", "file", "mime", "image/png", "uri", dataUri("image/png", PNG))));
            return null;
        });
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("preserves a PNG above the generic text limit as native media")
    void preservesAPNGAboveTheGenericTextLimitAsNativeMedia() {
        // Upstream generates the PNG with @silvia-odwyer/photon-node and runs it through Image.normalize, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("returns the original image when the resizer is unavailable")
    void returnsTheOriginalImageWhenTheResizerIsUnavailable() {
        // Upstream runs the read through Image.normalize with a resizer that always fails, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("drops undecodable image data from the outcome")
    void dropsUndecodableImageDataFromTheOutcome() {
        // The "[1 image omitted: could not be decoded.]" note comes from Image.normalize, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("drops oversized images from the outcome when resizing is disabled")
    void dropsOversizedImagesFromTheOutcomeWhenResizingIsDisabled() {
        // The "[1 image omitted: could not be resized below the image size limit.]" note comes from Image.normalize.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("resizes images to configured dimensions before returning media")
    void resizesImagesToConfiguredDimensionsBeforeReturningMedia() {
        // Image resizing (Photon) is in core/src/image.ts, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("stores large opaque PNG screenshots as JPEG")
    void storesLargeOpaquePNGScreenshotsAsJPEG() {
        // JPEG transcoding of screenshots is in core/src/image.ts, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("keeps fitting PNGs that are small, transparent, or smaller than their JPEG")
    void keepsFittingPNGsThatAreSmallTransparentOrSmallerThanTheirJPEG() {
        // Image.normalize decisions are in core/src/image.ts, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("accepts PNG candidates at the exact base64 limit and skips them one byte below")
    void acceptsPNGCandidatesAtTheExactBase64LimitAndSkipsThemOneByteBelow() {
        // The maxBase64Bytes checks are in core/src/image.ts, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @Disabled("needs: core/src/image.ts")
    @DisplayName("drops images that cannot fit max base64 bytes after resize attempts")
    void dropsImagesThatCannotFitMaxBase64BytesAfterResizeAttempts() {
        // The maxBase64Bytes checks are in core/src/image.ts, which is not ported.
        throw new UnsupportedOperationException("needs: core/src/image.ts");
    }

    @Test
    @DisplayName("returns supported image contents despite a misleading binary extension")
    void returnsSupportedImageContentsDespiteAMisleadingBinaryExtension() {
        T.live(() -> {
            h.probe.readBytes = png();
            expect(h.read("pixel.bin", Map.of())).toMatchObject(Map.of("status", "completed",
                    "content", List.of(Map.of("type", "text"),
                            Map.of("type", "file", "mime", "image/png", "name", "pixel.bin"))));
            return null;
        });
    }

    @Test
    @DisplayName("returns PDFs as native media")
    void returnsPDFsAsNativeMedia() {
        T.live(() -> {
            String pdf = "JVBERi0xLjcK";
            h.probe.readBytes = Base64.getDecoder().decode(pdf);
            expect(h.read("document.pdf", Map.of())).toMatchObject(Map.of("status", "completed",
                    "output", Map.of("type", "media", "uri", fileUri(h.cwd + "/document.pdf"),
                            "mime", "application/pdf", "name", "document.pdf"),
                    "content", List.of(Map.of("type", "text", "text", "PDF read successfully"),
                            Map.of("type", "file", "uri", dataUri("application/pdf", pdf),
                                    "mime", "application/pdf", "name", "document.pdf"))));
            return null;
        });
    }

    @Test
    @Disabled("needs: core/src/session/model-request.ts")
    @DisplayName("returns audio as native media that only reaches models accepting audio")
    void returnsAudioAsNativeMediaThatOnlyReachesModelsAcceptingAudio() {
        // Upstream also runs the result through unsupportedParts (core/src/session/model-request.ts), which is not ported.
        T.live(() -> {
            h.probe.readBytes = "\0\0\0\u0018ftypM4A \0\0\0\0M4A isom".getBytes(StandardCharsets.ISO_8859_1);
            Map<String, Object> result = h.read("clip.m4a", Map.of());
            expect(result).toMatchObject(Map.of("status", "completed", "content", List.of(
                    Map.of("type", "text", "text", "Audio read successfully"),
                    Map.of("type", "file", "mime", "audio/mp4", "name", "clip.m4a"))));
            return null;
        });
    }

    @Test
    @DisplayName("attaches real image and PDF files without their bytes in the structured output")
    void attachesRealImageAndPDFFilesWithoutTheirBytesInTheStructuredOutput() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                Harness real = Harness.real(abs(dir.path));
                record File(String name, String mime, String text, byte[] bytes) {}
                for (File file : List.of(
                        new File("pixel.png", "image/png", "Image read successfully", png()),
                        new File("document.pdf", "application/pdf", "PDF read successfully",
                                "%PDF-1.7\ncontent".getBytes(StandardCharsets.UTF_8)))) {
                    String absolute = dir.path.resolve(file.name()).toString();
                    Files.write(Paths.get(absolute), file.bytes());

                    Map<String, Object> result = real.read(file.name(), Map.of());

                    expect(result.get("status")).toBe("completed");
                    expect(result.get("output")).toEqual(Map.of("type", "media", "uri", fileUri(absolute),
                            "mime", file.mime(), "name", file.name()));
                    expect(result.get("content")).toEqual(List.of(
                            Map.of("type", "text", "text", file.text()),
                            Map.of("type", "file", "uri", dataUri(file.mime(), Base64.getEncoder().encodeToString(file.bytes())),
                                    "mime", file.mime(), "name", file.name())));
                }
            }
            return null;
        });
    }

    @Test
    @DisplayName("returns expected filesystem failures to the model")
    void returnsExpectedFilesystemFailuresToTheModel() {
        T.live(() -> {
            h.probe.readBytes = "one\narchive\u0000\n".getBytes(StandardCharsets.UTF_8);
            expect(h.read("archive.dat", Map.of("offset", 2, "limit", 1))).toEqual(Map.of("status", "error",
                    "error", Map.of("type", "unknown", "message", "Cannot read binary file: archive.dat")));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/archive.dat"));
            return null;
        });
    }

    @Test
    @DisplayName("preserves actionable read failure messages")
    void preservesActionableReadFailureMessages() {
        T.live(() -> {
            h.probe.readFailure = MemoryFiles.wrongKind("target", "other");
            expect(h.read("target", Map.of())).toEqual(Map.of("status", "error",
                    "error", Map.of("type", "unknown", "message", "Path is not a file or directory: target")));
            return null;
        });
    }

    @Test
    @DisplayName("preserves unexpected filesystem defects")
    void preservesUnexpectedFilesystemDefects() {
        T.live(() -> {
            RuntimeException defect = new IllegalStateException("unexpected");
            h.probe.readDefect = defect;
            Exit<Read.Result, Object> exit = T.exit(h.execute("README.md", Map.of()));
            expect(exit instanceof Exit.Die<?, ?>).toBeTrue();
            expect(((Exit.Die<?, ?>) exit).defect()).toBe(defect);
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/README.md"));
            return null;
        });
    }

    @Test
    @DisplayName("does not read when permission is denied")
    void doesNotReadWhenPermissionIsDenied() {
        T.live(() -> {
            h.allow = false;
            expect(h.read("README.md", Map.of())).toEqual(Map.of("status", "error",
                    "error", Map.of("type", "permission.rejected", "message", "Permission denied: read")));
            expect(h.readPaths()).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("returns missing paths as model-visible tool failures")
    void returnsMissingPathsAsModelVisibleToolFailures() {
        T.live(() -> {
            String missingPath = "__missing_read_target__.txt";
            for (String name : List.of("__missing_read_target__.txt.bak", "copy___missing_read_target__.txt",
                    "old___missing_read_target__.txt", "other___missing_read_target__.txt", "unrelated.txt")) {
                h.seed(h.cwd + "/" + name, "x\n");
            }
            expect(h.read(missingPath, Map.of())).toEqual(Map.of("status", "error", "error", Map.of(
                    "type", "tool.execution",
                    "message", "File not found: " + missingPath
                            + "\n\nDid you mean one of these?\n__missing_read_target__.txt.bak\n"
                            + "old___missing_read_target__.txt\ncopy___missing_read_target__.txt")));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("sessionID", SESSION, "action", "read", "resources", List.of(missingPath), "save", List.of("*"))));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/" + missingPath));
            return null;
        });
    }

    @Test
    @DisplayName("names the first missing folder and its nearest existing parent")
    void namesTheFirstMissingFolderAndItsNearestExistingParent() {
        T.live(() -> {
            String requested = "__missing_read_folder__/src/file.ts";
            h.mkdir(h.cwd + "/__missing_read_folder__-old");
            expect(h.read(requested, Map.of())).toEqual(Map.of("status", "error", "error", Map.of(
                    "type", "tool.execution",
                    "message", String.join("\n\n",
                            "File not found: " + requested,
                            "The folder " + h.cwd + "/__missing_read_folder__ does not exist. The nearest folder that does is " + h.cwd + ".",
                            "Did you mean one of these?\n" + h.cwd + "/__missing_read_folder__-old"))));
            return null;
        });
    }

    @Test
    @DisplayName("trusts the environment, not this host, about which folders exist")
    void trustsTheEnvironmentNotThisHostAboutWhichFoldersExist() {
        T.live(() -> {
            String requested = h.cwd + "/__only_in_workspace__/file.ts";
            h.seed(h.cwd + "/__only_in_workspace__/file.tsx", "x\n");
            expect(h.read(requested, Map.of())).toEqual(Map.of("status", "error", "error", Map.of(
                    "type", "tool.execution",
                    "message", "File not found: " + requested
                            + "\n\nDid you mean one of these?\n" + h.cwd + "/__only_in_workspace__/file.tsx")));
            return null;
        });
    }

    @Test
    @DisplayName("suggests close names from the same folder")
    void suggestsCloseNamesFromTheSameFolder() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                String root = abs(dir.path);
                for (String file : List.of("typo/config.ts", "typo/db.ts", "ext/config.yaml", "case/README.md",
                        "short/db.ts", "short/io.ts", "short/api.ts", "short/build.ts")) {
                    put(root + "/" + file, "x\n");
                }
                expect(readMissing(root, "typo/conifg.ts")).toBe(
                        "File not found: typo/conifg.ts\n\nDid you mean one of these?\n" + Paths.get("typo", "config.ts"));
                expect(readMissing(root, "ext/config.yml")).toBe(
                        "File not found: ext/config.yml\n\nDid you mean one of these?\n" + Paths.get("ext", "config.yaml"));
                expect(readMissing(root, "short/ui.ts")).toBe("File not found: short/ui.ts");
                // Case-insensitive filesystems, such as macOS by default, simply read the file.
                expect(Arrays.asList(null,
                        "File not found: case/readme.md\n\nDid you mean one of these?\n" + Paths.get("case", "README.md")))
                        .toContain(readMissing(root, "case/readme.md"));
            }
            return null;
        });
    }

    @Test
    @DisplayName("ranks same-folder suggestions and shows at most three")
    void ranksSameFolderSuggestionsAndShowsAtMostThree() {
        T.live(() -> {
            // Listed worst first by name, which is the reverse of their rank: a typo, a containing name,
            // the same stem, and the same name in another case.
            for (String name : List.of("acnfig.ts", "cconfig.ts", "config.json", "Config.ts")) {
                h.seed(h.cwd + "/" + name, "x\n");
            }
            expect(messageOf(h.read("config.ts", Map.of()))).toBe(
                    "File not found: config.ts\n\nDid you mean one of these?\nConfig.ts\nconfig.json\ncconfig.ts");
            Eff.await(h.probe.remove(h.cwd + "/Config.ts"));
            expect(messageOf(h.read("config.ts", Map.of()))).toBe(
                    "File not found: config.ts\n\nDid you mean one of these?\nconfig.json\ncconfig.ts\nacnfig.ts");
            return null;
        });
    }

    @Test
    @DisplayName("suggests a path written from the parent of the location first")
    void suggestsAPathWrittenFromTheParentOfTheLocationFirst() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                String tmp = abs(dir.path);
                String repo = tmp + "/repo";
                put(repo + "/src/a.ts", "x\n");
                String requested = tmp + "/src/a.ts";

                expect(readFromLocation(repo, requested)).toBe(
                        "File not found: " + requested + "\n\nThe folder " + tmp + "/src does not exist. The nearest folder that does is "
                                + tmp + ".\n\nDid you mean one of these?\n" + repo + "/src/a.ts");
                put(tmp + "/src/a.tsx", "x\n");
                expect(readFromLocation(repo, requested)).toBe(
                        "File not found: " + requested + "\n\nDid you mean one of these?\n" + repo + "/src/a.ts\n"
                                + tmp + "/src/a.tsx");
            }
            return null;
        });
    }

    /** Upstream {@code readMissing(directory, file)} for an absolute path, with the location at {@code directory}. */
    static String readFromLocation(String directory, String file) {
        return readMissing(directory, file);
    }

    @Test
    @DisplayName("suggests close folder names from the nearest existing folder")
    void suggestsCloseFolderNamesFromTheNearestExistingFolder() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                String tmp = abs(dir.path);
                put(tmp + "/lib/x.ts", "x\n");
                expect(readMissing(tmp, "libs/x.ts")).toBe(
                        "File not found: libs/x.ts\n\nThe folder " + tmp + "/libs does not exist. The nearest folder that does is "
                                + tmp + ".\n\nDid you mean one of these?\n" + tmp + "/lib");
            }
            return null;
        });
    }

    @Test
    @DisplayName("recovers a unique file whose non-breaking spaces differ")
    void recoversAUniqueFileWhoseNonBreakingSpacesDiffer() {
        T.live(() -> {
            String requested = "Screenshot 2026-08-27 3.15 PM.png";
            String recovered = "Screenshot 2026-08-27 3.15 PM.png";
            h.seed(h.cwd + "/" + recovered, "hello");

            Map<String, Object> result = h.read(requested, Map.of());
            expect(result).toMatchObject(Map.of("status", "completed", "content", List.of(
                    Map.of("type", "text", "text", "Read file " + recovered + ", lines 1-1\n1: hello"))));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("action", "read", "resources", List.of(requested)),
                    Map.of("action", "read", "resources", List.of(recovered))));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/" + requested, h.cwd + "/" + recovered));
            expect(h.listCalls()).toEqual(List.of(h.cwd));
            return null;
        });
    }

    @Test
    @DisplayName("recovers an external filename without repeating directory approval")
    void recoversAnExternalFilenameWithoutRepeatingDirectoryApproval() {
        T.live(() -> {
            String directory = "/external-read";
            String requested = directory + "/report final.txt";
            String recovered = directory + "/report final.txt";
            h.seed(recovered, "hello");

            expect(h.read(requested, Map.of())).toMatchObject(Map.of("status", "completed"));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("action", "external_directory", "resources", List.of(directory + "/*")),
                    Map.of("action", "read", "resources", List.of(requested)),
                    Map.of("action", "read", "resources", List.of(recovered))));
            expect(h.readPaths()).toEqual(List.of(requested, recovered));
            return null;
        });
    }

    @Test
    @DisplayName("does not read a recovered filename denied by its own read rules")
    void doesNotReadARecoveredFilenameDeniedByItsOwnReadRules() {
        T.live(() -> {
            String requested = h.cwd + "/report final.txt";
            String recovered = h.cwd + "/report final.txt";
            h.deniedResource = "report final.txt";
            h.seed(recovered, "hello");

            expect(h.read(requested, Map.of())).toMatchObject(Map.of("status", "error",
                    "error", Map.of("type", "permission.rejected")));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("action", "read", "resources", List.of("report final.txt")),
                    Map.of("action", "read", "resources", List.of("report final.txt"))));
            expect(h.readPaths()).toEqual(List.of(requested));
            return null;
        });
    }

    @Test
    @DisplayName("does not recover ambiguous files")
    void doesNotRecoverAmbiguousFiles() {
        T.live(() -> {
            String requested = "report final.txt";
            h.seed(h.cwd + "/report final.txt", "x\n");
            h.seed(h.cwd + "/report final.txt", "x\n");

            expect(h.read(requested, Map.of())).toMatchObject(Map.of("status", "error",
                    "error", Map.of("message", "File not found: " + requested)));
            expect(h.assertions).toHaveLength(1);
            expect(h.readPaths()).toHaveLength(1);
            return null;
        });
    }

    @Test
    @DisplayName("does not recover a directory")
    void doesNotRecoverADirectory() {
        T.live(() -> {
            String requested = "report final";
            String recovered = "report final";
            h.mkdir(h.cwd + "/" + recovered);

            expect(h.read(requested, Map.of())).toMatchObject(Map.of("status", "error",
                    "error", Map.of("message", "File not found: " + requested)));
            expect(h.assertions).toHaveLength(1);
            expect(h.readPaths()).toHaveLength(1);
            return null;
        });
    }

    @Test
    @DisplayName("lists a bounded directory page through read")
    void listsABoundedDirectoryPageThroughRead() {
        T.live(() -> {
            String source = h.cwd + "/src";
            h.mkdir(source + "/assets");
            h.mkdir(source + "/components");
            for (String name : List.of("index.ts", "z1.ts", "z2.ts")) h.seed(source + "/" + name, "x\n");

            Map<String, Object> result = h.read("src", Map.of("offset", 2, "limit", 2));
            expect(result).toMatchObject(Map.of("status", "completed",
                    "output", Map.of("type", "directory", "entries", List.of("components/", "index.ts"), "next", 4)));
            expect(result.get("metadata")).toEqual(Map.of("truncated", true));
            expect(result.get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Read directory src, entries 2-3\ncomponents/\nindex.ts\n[Output truncated. Continue reading with offset: 4]")));
            expect(h.assertionMaps()).toMatchObject(List.of(
                    Map.of("sessionID", SESSION, "action", "read", "resources", List.of("src"), "save", List.of("*"))));
            expect(sorted(h.readPaths())).toEqual(List.of(source, source + "/AGENTS.md", source + "/CLAUDE.md"));
            return null;
        });
    }

    static List<String> sorted(List<String> values) {
        List<String> out = new ArrayList<>(values);
        out.sort(null);
        return out;
    }

    @Test
    @DisplayName("normalizes a zero directory offset in the model heading")
    void normalizesAZeroDirectoryOffsetInTheModelHeading() {
        T.live(() -> {
            for (String name : List.of("index.ts", "zzz.ts")) h.seed(h.cwd + "/src/" + name, "x\n");

            Map<String, Object> result = h.read("src", Map.of("offset", 0, "limit", 1));
            expect(result.get("status")).toBe("completed");
            expect(result.get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Read directory src, entries 1-1\nindex.ts\n[Output truncated. Continue reading with offset: 2]")));
            expect(sorted(h.readPaths())).toEqual(List.of(h.cwd + "/src", h.cwd + "/src/AGENTS.md", h.cwd + "/src/CLAUDE.md"));
            return null;
        });
    }

    @Test
    @DisplayName("does not list a directory when permission is denied")
    void doesNotListADirectoryWhenPermissionIsDenied() {
        T.live(() -> {
            h.allow = false;
            expect(h.read("src", Map.of())).toEqual(Map.of("status", "error",
                    "error", Map.of("type", "permission.rejected", "message", "Permission denied: read")));
            expect(h.readPaths()).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("forwards pagination and returns bounded text pages with continuation")
    void forwardsPaginationAndReturnsBoundedTextPagesWithContinuation() {
        T.live(() -> {
            h.seed(h.cwd + "/large.txt", "a\nhello\nc\n");

            Map<String, Object> result = h.read("large.txt", Map.of("offset", 2, "limit", 1));
            expect(result).toMatchObject(Map.of("status", "completed"));
            expect(result.get("output")).toEqual(Map.of("type", "text", "content", "hello", "offset", 2, "next", 3));
            expect(result.get("metadata")).toEqual(Map.of("truncated", true));
            expect(result.get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Read file large.txt, lines 2-2\n2: hello\n[Output truncated. Continue reading with offset: 3]")));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/large.txt"));

            Map<String, Object> following = h.read("large.txt", Map.of("offset", 3));
            expect(following).toMatchObject(Map.of("status", "completed"));
            expect(following.get("output")).toEqual(Map.of("type", "text", "content", "c", "offset", 3));
            expect(following.get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Read file large.txt, lines 3-3\n3: c")));
            return null;
        });
    }

    @Test
    @DisplayName("forwards a negative offset and shows the real line numbers and continuation")
    void forwardsANegativeOffsetAndShowsTheRealLineNumbersAndContinuation() {
        T.live(() -> {
            List<String> lines = new ArrayList<>();
            for (int index = 0; index < 13; index++) {
                lines.add(index == 8 ? "nine" : index == 9 ? "ten" : "line " + (index + 1));
            }
            h.seed(h.cwd + "/log.txt", String.join("\n", lines));

            Map<String, Object> result = h.read("log.txt", Map.of("offset", -5, "limit", 2));
            expect(result.get("status")).toBe("completed");
            expect(result.get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Read file log.txt, lines 9-10\n9: nine\n10: ten\n[Output truncated. Continue reading with offset: 11]")));
            expect(h.readPaths()).toEqual(List.of(h.cwd + "/log.txt"));
            return null;
        });
    }

    @Test
    @DisplayName("returns the negative directory offset error to the model")
    void returnsTheNegativeDirectoryOffsetErrorToTheModel() {
        T.live(() -> {
            h.mkdir(h.cwd + "/src");
            expect(h.read("src", Map.of("offset", -5))).toEqual(Map.of("status", "error", "error", Map.of(
                    "type", "unknown", "message", "A negative offset only works for files, and src is a directory")));
            return null;
        });
    }

    @Test
    @Disabled("needs: core/src/skill.ts")
    @DisplayName("reads virtual skill:// files and directories from Skill.Service without external_directory approval")
    void readsVirtualSkillFilesAndDirectoriesFromSkillServiceWithoutExternalDirectoryApproval() {
        // Upstream registers skills in the Skill service and reads skill:// addresses through it. The service is not ported,
        // so the Skills fake knows no skills and no address resolves.
        T.live(() -> {
            expect(h.read("skill://guide/references/style.md", Map.of("offset", 2, "limit", 1)))
                    .toMatchObject(Map.of("status", "error"));
            return null;
        });
    }

    static String abs(Path path) {
        return path.toString();
    }
}
