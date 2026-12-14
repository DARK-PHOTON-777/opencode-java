package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import opencode.ai.Tool;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.core.environment.Files.Files_;
import opencode.core.environment.Files.ReadResult;
import opencode.core.environment.Files.Range;
import opencode.core.tool.Runtime;
import opencode.core.tool.plugin.Edit;
import opencode.core.tool.plugin.FileDiff;
import opencode.core.tool.plugin.Write;
import opencode.schema.FileDiff.Info;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-write.test.ts. The upstream harness builds a Location, a tool registry and the plugin host;
 * here the tool is driven through {@link Write#execute} with the {@link Fixture} standing in for file access, the
 * permission service, the formatter and the files backend. The shared fixture is nested here because the build
 * compiles only the test classes named on the command line.
 */
@DisplayName("WriteTool")
public final class ToolWriteTest {

    static final String SESSION = "ses_write_tool_test";

    /** One files-backend read attempt: the path, the range (null = whole file) and whether it succeeded. */
    public record Read(String target, Range range, boolean ok) {}

    /** A settled tool call, shaped like upstream's {@code status: completed | error} result. */
    public record Settled(String status, String output, Map<String, Object> metadata, String errorType,
            String errorMessage) {
        /** The upstream object shape, for {@code toEqual}. */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            if (status.equals("completed")) {
                map.put("status", "completed");
                map.put("output", output);
                map.put("content", List.of(Map.of("type", "text", "text", output)));
            } else {
                map.put("status", "error");
                map.put("error", Map.of("type", errorType, "message", errorMessage));
            }
            return map;
        }
    }

    /**
     * Upstream {@code executeTool}: runs an execute effect and settles it. A permission settlement is
     * {@code permission.rejected}; any other failure is {@code tool.execution}.
     */
    public static <A> Settled settle(Effect<A, Object> effect) {
        Exit<A, Object> exit = T.exit(effect);
        return switch (exit) {
            case Exit.Success<A, Object> success -> {
                Object value = success.value();
                if (value instanceof Edit.Result edit) {
                    yield new Settled("completed", edit.output(), edit.metadata(), null, null);
                }
                yield new Settled("completed", ((Write.Result) value).output(), null, null, null);
            }
            case Exit.Failure<A, Object> failure -> {
                Object error = failure.error();
                Runtime.Failure settled = Runtime.settleError(error);
                String type = Runtime.findSettlement(error) != null ? "permission.rejected" : "tool.execution";
                yield new Settled("error", null, null, type, settled.message());
            }
            case Exit.Die<A, Object> die -> throw new AssertionError(die.defect());
        };
    }

    /** The write tool's {@code files} metadata entries. */
    @SuppressWarnings("unchecked")
    public static List<Info> files(Map<String, Object> metadata) {
        return (List<Info>) metadata.get("files");
    }

    /**
     * The shared fixture: a real files backend recording reads and writes, plus fakes for file access (resolution
     * relative to a base directory, external-directory approval), permission, and the formatter.
     */
    public static final class Fixture implements Files_, FileAccess.Service, Permission.Service, Formatter.Service {
        public final Path base;
        public final List<Permission.AssertInput> assertions = new ArrayList<>();
        public final List<String> writes = new ArrayList<>();
        public final List<Read> reads = new ArrayList<>();
        /** Successful reads so far (upstream {@code fixture.reads} in the edit tests). */
        public int successfulReads;
        public String denyAction;
        public boolean readAllowed = true;
        public Supplier<Effect<Void, Object>> afterRead = () -> Effect.succeed(null);
        public Consumer<Permission.AssertInput> onAssert = input -> {};
        public Function<String, Effect<Boolean, Object>> formatFile = file -> Effect.succeed(false);
        public final FileMutation.Service fileMutation;
        public final FileWrite.Service fileWrite;

        public Fixture(Path base) throws IOException {
            this.base = base.toRealPath();
            this.fileMutation = new FileMutation.Live(this);
            this.fileWrite = new FileWrite.Live(this, fileMutation, this, this);
        }

        public FileAccess.Invocation invocation() {
            return new FileAccess.Invocation(SESSION, "call");
        }

        /** Upstream {@code Environment.NotFound}. */
        static TaggedErr notFound(String path) {
            return new TaggedErr("Environment.NotFound", new Rec(Map.of("path", path)), null);
        }

        /** Upstream {@code Environment.WrongKind}. */
        static TaggedErr wrongKind(String path, String actual) {
            return new TaggedErr("Environment.WrongKind", new Rec(Map.of("path", path, "actual", actual)), null);
        }

        /** Runs an I/O action inside an effect: a checked failure becomes a defect, as in a crashed backend. */
        @FunctionalInterface
        interface IoAction<A> {
            A run() throws IOException;
        }

        static <A> Effect<A, Object> io(IoAction<A> action) {
            return Effect.suspend(() -> {
                try {
                    return Effect.succeed(action.run());
                } catch (IOException e) {
                    return Effect.die(e);
                }
            });
        }

        private static String type(Path path) {
            if (Files.isSymbolicLink(path)) return "symlink";
            if (Files.isDirectory(path)) return "directory";
            return "file";
        }

        private static opencode.schema.Environment.FileInfo info(Path path) throws IOException {
            return new opencode.schema.Environment.FileInfo(type(path), Files.size(path),
                    Files.getLastModifiedTime(path).toMillis());
        }

        @Override
        public Effect<ReadResult, Object> read(String path, Range range) {
            return Effect.suspend(() -> {
                Path file = Path.of(path);
                if (!Files.exists(file)) {
                    reads.add(new Read(path, range, false));
                    return Effect.fail(notFound(path));
                }
                if (Files.isDirectory(file)) {
                    reads.add(new Read(path, range, false));
                    return Effect.fail(wrongKind(path, "directory"));
                }
                return io(() -> {
                    byte[] bytes = Files.readAllBytes(file);
                    reads.add(new Read(path, range, true));
                    successfulReads++;
                    byte[] sliced = range == null ? bytes : slice(bytes, range);
                    return new ReadResult(info(file), sliced);
                }).flatMap(result -> Effect.<ReadResult, Object>succeed(result)
                        .flatMap(value -> afterRead.get().map(ignored -> value)));
            });
        }

        private static byte[] slice(byte[] bytes, Range range) {
            int start = (int) Math.min(range.offset(), bytes.length);
            int end = (int) Math.min(bytes.length, start + range.length());
            return java.util.Arrays.copyOfRange(bytes, start, end);
        }

        @Override
        public Effect<Void, Object> write(String path, byte[] bytes) {
            return Effect.suspend(() -> {
                writes.add(path);
                return io(() -> {
                    Path file = Path.of(path);
                    Files.createDirectories(file.getParent());
                    Files.write(file, bytes);
                    return null;
                });
            });
        }

        @Override
        public Effect<opencode.schema.Environment.FileInfo, Object> stat(String path) {
            return Effect.suspend(() -> {
                Path file = Path.of(path);
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return Effect.fail(notFound(path));
                return io(() -> info(file));
            });
        }

        @Override
        public Effect<Void, Object> append(String path, byte[] bytes) {
            return Effect.die(new UnsupportedOperationException("fixture: append"));
        }

        @Override
        public Effect<List<opencode.schema.Environment.DirEntry>, Object> list(String path) {
            return Effect.die(new UnsupportedOperationException("fixture: list"));
        }

        @Override
        public Effect<Void, Object> remove(String path) {
            return Effect.die(new UnsupportedOperationException("fixture: remove"));
        }

        @Override
        public Effect<Void, Object> move(String from, String to) {
            return Effect.die(new UnsupportedOperationException("fixture: move"));
        }

        @Override
        public Effect<Void, Object> mkdir(String path) {
            return Effect.die(new UnsupportedOperationException("fixture: mkdir"));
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
            return new FileAccess.Target(absolute.toString(), resource, new FileAccess.Environment(this));
        }

        @Override
        public Effect<FileAccess.Target, Object> resolve(String path, String kind) {
            return io(() -> target(path));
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
                    if (Path.of(target.absolute()).startsWith(base)) continue;
                    Path directory = Path.of(target.absolute()).getParent();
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
                onAssert.accept(input);
                if (input.action().equals(denyAction)) {
                    return Effect.fail(new Permission.BlockedError(List.of(), input.action(), input.resources()));
                }
                return Effect.succeed(null);
            });
        }

        @Override
        public Effect<Boolean, Object> allows(Permission.AssertInput input) {
            return Effect.succeed(input.action().equals("read") && readAllowed);
        }

        @Override
        public Effect<Boolean, Object> file(FileAccess.Target target) {
            return formatFile.apply(target.absolute());
        }
    }

    /** Upstream {@code call(input)}: the write tool's execute for a relative or absolute path. */
    static Effect<Write.Result, Object> call(Fixture fixture, String path, String content) {
        return Write.execute(fixture.fileWrite, new Write.Input(path, content), fixture.invocation());
    }

    @Test
    @DisplayName("registers and creates a relative file through FileMutation once")
    void registersAndCreatesARelativeFileThroughFileMutationOnce() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            // Upstream also lists the codemode `execute` entry from the registry, which is not ported.
            ToolDefinition definition = Tool.compiled(Write.tool(fixture.fileWrite,
                    call -> new FileAccess.Invocation(SESSION, call.id()))).definition();
            expect(definition.name()).toBe("write");
            expect(definition.outputSchema()).toEqual(Map.of("type", "string"));

            Settled settled = settle(call(fixture, "src/new.txt", "created"));
            expect(settled.toMap()).toEqual(Map.of(
                    "status", "completed",
                    "output", "Created file successfully: src/new.txt",
                    "content", List.of(Map.of("type", "text", "text", "Created file successfully: src/new.txt"))));
            expect(Files.readString(tmp.path.resolve("src/new.txt"))).toBe("created");
            expect(fixture.assertions.size()).toBe(1);
            Permission.AssertInput assertion = fixture.assertions.get(0);
            expect(assertion.sessionID()).toBe(SESSION);
            expect(assertion.action()).toBe("edit");
            expect(assertion.resources()).toEqual(List.of("src/new.txt"));
            expect(assertion.save()).toEqual(List.of("*"));
            List<Info> files = files(assertion.metadata());
            expect(files.size()).toBe(1);
            expect(files.get(0).file()).toBe("src/new.txt");
            expect(files.get(0).status()).toBe("added");
            expect(files.get(0).additions()).toBe(1);
            expect(files.get(0).deletions()).toBe(0);
            expect(files.get(0).patch().contains("+created")).toBeTrue();
            expect(fixture.writes).toEqual(List.of(fixture.base.resolve("src/new.txt").toString()));
            return null;
        });
    }

    @Test
    @DisplayName("formats the committed file")
    void formatsTheCommittedFile() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            fixture.formatFile = file -> Eff.gen(() -> {
                Files.writeString(Path.of(file), Files.readString(Path.of(file)).toUpperCase());
                return true;
            });
            expect(settle(call(fixture, "formatted.txt", "format me")).status()).toBe("completed");
            expect(Files.readString(tmp.path.resolve("formatted.txt"))).toBe("FORMAT ME");
            return null;
        });
    }

    @Test
    @DisplayName("overwrites a relative existing file and reports that it wrote the file")
    void overwritesARelativeExistingFileAndReportsThatItWroteTheFile() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            Files.writeString(tmp.path.resolve("existing.txt"), "before");
            Settled settled = settle(call(fixture, "existing.txt", "after"));
            expect(settled.toMap()).toEqual(Map.of(
                    "status", "completed",
                    "output", "Wrote file successfully: existing.txt",
                    "content", List.of(Map.of("type", "text", "text", "Wrote file successfully: existing.txt"))));
            List<Info> files = files(fixture.assertions.get(0).metadata());
            expect(files.get(0).file()).toBe("existing.txt");
            expect(files.get(0).status()).toBe("modified");
            expect(files.get(0).additions()).toBe(1);
            expect(files.get(0).deletions()).toBe(1);
            expect(Pattern.compile("-before[\\s\\S]*\\+after").matcher(files.get(0).patch()).find()).toBeTrue();
            expect(Files.readString(tmp.path.resolve("existing.txt"))).toBe("after");
            expect(fixture.writes.size()).toBe(1);
            return null;
        });
    }

    @Test
    @DisplayName("preserves exactly one BOM when overwriting existing files")
    void preservesExactlyOneBomWhenOverwritingExistingFiles() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            // The formatter writes three BOMs; the sync step must bring it back to one.
            fixture.formatFile = file -> Eff.gen(() -> {
                Files.writeString(Path.of(file), "﻿﻿﻿"
                        + Files.readString(Path.of(file)).replaceFirst("^﻿+", ""));
                return true;
            });
            Files.writeString(tmp.path.resolve("preserved.txt"), "﻿before");
            Files.writeString(tmp.path.resolve("deduplicated.txt"), "﻿before");
            settle(call(fixture, "preserved.txt", "after"));
            settle(call(fixture, "deduplicated.txt", "﻿after"));
            expect(Files.readString(tmp.path.resolve("preserved.txt"))).toBe("﻿after");
            expect(Files.readString(tmp.path.resolve("deduplicated.txt"))).toBe("﻿after");
            return null;
        });
    }

    @Test
    @DisplayName("accepts an absolute file path inside the active Location")
    void acceptsAnAbsoluteFilePathInsideTheActiveLocation() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            Path target = tmp.path.resolve("absolute.txt");
            Settled settled = settle(call(fixture, target.toString(), "inside"));
            expect(settled.status()).toBe("completed");
            expect(settled.output()).toBe("Created file successfully: absolute.txt");
            expect(fixture.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("edit"));
            expect(Files.readString(target)).toBe("inside");
            return null;
        });
    }

    @Test
    @DisplayName("writes an external symlink target with only its in-location permission")
    void writesAnExternalSymlinkTargetWithOnlyItsInLocationPermission() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Path target = outside.path.resolve("external.txt");
            Files.writeString(target, "before");
            Files.createSymbolicLink(active.path.resolve("link.txt"), target);
            Fixture fixture = new Fixture(active.path);
            Settled settled = settle(call(fixture, "link.txt", "after"));
            expect(settled.status()).toBe("completed");
            expect(fixture.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("edit"));
            expect(fixture.assertions.get(0).resources()).toEqual(List.of("link.txt"));
            expect(Files.readString(target)).toBe("after");
            return null;
        });
    }

    @Test
    @DisplayName("approves an explicit external absolute path before edit")
    void approvesAnExplicitExternalAbsolutePathBeforeEdit() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Fixture fixture = new Fixture(active.path);
            Path target = outside.path.resolve("external.txt");
            Settled settled = settle(call(fixture, target.toString(), "external"));
            expect(fixture.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("external_directory", "edit"));
            expect(fixture.assertions.get(0).resources())
                    .toEqual(List.of(outside.path.resolve("*").toString().replace('\\', '/')));
            expect(fixture.assertions.get(1).resources()).toEqual(List.of(target.toString().replace('\\', '/')));
            expect(fixture.assertions.get(1).save()).toEqual(List.of("*"));
            expect(settled.status()).toBe("completed");
            expect(settled.output()).toBe("Created file successfully: " + target.toString().replace('\\', '/'));
            expect(Files.readString(target)).toBe("external");
            expect(fixture.writes).toEqual(List.of(target.toString()));
            return null;
        });
    }

    @Test
    @DisplayName("saves external directory approval at the nearest project directory")
    void savesExternalDirectoryApprovalAtTheNearestProjectDirectory() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Path repo = outside.path.resolve("repo");
            Path nested = repo.resolve("packages").resolve("app");
            Files.createDirectories(repo.resolve(".git"));
            Files.createDirectories(nested);
            Fixture fixture = new Fixture(active.path);
            settle(call(fixture, nested.resolve("external.txt").toString(), "external"));
            Permission.AssertInput first = fixture.assertions.get(0);
            expect(first.action()).toBe("external_directory");
            expect(first.resources()).toEqual(List.of(nested.resolve("*").toString().replace('\\', '/')));
            expect(first.save()).toEqual(List.of(repo.resolve("*").toString().replace('\\', '/')));
            return null;
        });
    }

    @Test
    @DisplayName("does not write when external_directory or edit approval is denied")
    void doesNotWriteWhenExternalDirectoryOrEditApprovalIsDenied() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            String external = outside.path.resolve("denied.txt").toString();
            Fixture fixture = new Fixture(active.path);
            fixture.denyAction = "external_directory";
            expect(settle(call(fixture, external, "blocked")).toMap()).toEqual(Map.of(
                    "status", "error",
                    "error", Map.of("type", "permission.rejected", "message", "Permission denied: external_directory")));
            expect(fixture.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("external_directory"));
            expect(fixture.writes).toEqual(List.of());

            Fixture deniedEdit = new Fixture(active.path);
            deniedEdit.denyAction = "edit";
            expect(settle(call(deniedEdit, "denied.txt", "blocked")).toMap()).toEqual(Map.of(
                    "status", "error",
                    "error", Map.of("type", "permission.rejected", "message", "Permission denied: edit")));
            expect(deniedEdit.assertions.stream().map(Permission.AssertInput::action).toList())
                    .toEqual(List.of("edit"));
            expect(deniedEdit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("creates a new unformatted file without span failures or post-write reads")
    void createsANewUnformattedFileWithoutSpanFailuresOrPostWriteReads() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture fixture = new Fixture(tmp.path);
            // Upstream also asserts FileMutation.* tracing spans through an Effect Tracer, which effect4j does not
            // have; only the reads and the outcome are checked here.
            Settled settled = settle(call(fixture, "src/fresh.txt", "hello"));
            expect(settled.status()).toBe("completed");
            Path target = fixture.base.resolve("src").resolve("fresh.txt");
            // Only the pre-write diff probe and the 3-byte BOM header check run; the written file is not re-read.
            expect(fixture.reads.size()).toBe(2);
            expect(fixture.reads.get(0)).toEqual(new Read(target.toString(), null, false));
            expect(fixture.reads.get(1)).toEqual(new Read(target.toString(), new Range(0, 3), false));
            return null;
        });
    }
}
