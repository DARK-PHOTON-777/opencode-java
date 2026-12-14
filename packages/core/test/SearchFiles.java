package opencode.core;

import effect4j.Effect;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.core.environment.Files.Files_;
import opencode.core.environment.Files.Range;
import opencode.core.environment.Files.ReadResult;
import opencode.schema.Environment.DirEntry;
import opencode.schema.Environment.FileInfo;

/**
 * Test backend: the environment files of the search tests, on the real disk. Only the operations the search code and
 * the search tests use are implemented ({@code list}, {@code read}, {@code stat}, {@code realpath}); the rest die.
 * A read with a null range returns the whole file, as in {@code FileAccess}'s convention (see the status file).
 */
public final class SearchFiles implements Files_ {

    /** One I/O action that may throw; a checked failure becomes a defect, as in a crashed backend. */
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

    /** Upstream {@code Environment.NotFound}. */
    static TaggedErr notFound(String path) {
        return new TaggedErr("Environment.NotFound", new Rec(Map.of("path", path)), null);
    }

    /** Upstream {@code Environment.WrongKind}. */
    static TaggedErr wrongKind(String path, String actual) {
        return new TaggedErr("Environment.WrongKind", new Rec(Map.of("path", path, "actual", actual)), null);
    }

    private static String type(Path path) {
        if (Files.isSymbolicLink(path)) return "symlink";
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return "directory";
        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return "file";
        return "other";
    }

    @Override
    public Effect<ReadResult, Object> read(String path, Range range) {
        return Effect.suspend(() -> {
            Path file = Path.of(path);
            if (!Files.exists(file)) return Effect.fail(notFound(path));
            if (Files.isDirectory(file)) return Effect.fail(wrongKind(path, "directory"));
            return io(() -> {
                byte[] bytes = Files.readAllBytes(file);
                FileInfo info = new FileInfo("file", bytes.length, Files.getLastModifiedTime(file).toMillis());
                if (range == null) return new ReadResult(info, bytes);
                int start = (int) Math.min(range.offset(), bytes.length);
                int end = (int) Math.min(bytes.length, start + range.length());
                return new ReadResult(info, java.util.Arrays.copyOfRange(bytes, start, end));
            });
        });
    }

    @Override
    public Effect<List<DirEntry>, Object> list(String path) {
        return Effect.suspend(() -> {
            Path directory = Path.of(path);
            if (!Files.exists(directory)) return Effect.fail(notFound(path));
            if (!Files.isDirectory(directory)) return Effect.fail(wrongKind(path, type(directory)));
            return io(() -> {
                List<DirEntry> entries = new ArrayList<>();
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
                    for (Path child : stream) {
                        entries.add(new DirEntry(child.getFileName().toString(), type(child)));
                    }
                }
                return entries;
            });
        });
    }

    @Override
    public Effect<FileInfo, Object> stat(String path) {
        return Effect.suspend(() -> {
            Path file = Path.of(path);
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return Effect.fail(notFound(path));
            return io(() -> {
                BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                return new FileInfo(type(file), attributes.size(), attributes.lastModifiedTime().toMillis());
            });
        });
    }

    @Override
    public Effect<String, Object> realpath(String path) {
        return io(() -> Path.of(path).toRealPath().toString());
    }

    @Override
    public Effect<Void, Object> write(String path, byte[] bytes) {
        return Effect.die(new UnsupportedOperationException("search fixture: write"));
    }

    @Override
    public Effect<Void, Object> append(String path, byte[] bytes) {
        return Effect.die(new UnsupportedOperationException("search fixture: append"));
    }

    @Override
    public Effect<Void, Object> remove(String path) {
        return Effect.die(new UnsupportedOperationException("search fixture: remove"));
    }

    @Override
    public Effect<Void, Object> move(String from, String to) {
        return Effect.die(new UnsupportedOperationException("search fixture: move"));
    }

    @Override
    public Effect<Void, Object> mkdir(String path) {
        return Effect.die(new UnsupportedOperationException("search fixture: mkdir"));
    }
}
