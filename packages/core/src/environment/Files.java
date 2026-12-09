package opencode.core.environment;

import effect4j.Effect;
import effect4j.Option;
import effect4j.Stream;
import java.util.List;

/**
 * Port of environment/files.ts (namespace {@code EnvironmentFiles}). Error values are the schema package's tagged
 * errors ({@code Environment.NotFound}, {@code Environment.WrongKind}, {@code Environment.Failed}); they travel as the
 * untyped error {@code E = Object} of each effect.
 */
public final class Files {
    private Files() {}

    /** Upstream {@code { offset, length }} read range. */
    public record Range(long offset, long length) {}

    /** Upstream {@code StreamOptions}. Null fields are undefined. */
    public record StreamOptions(Long offset, Long bytesToRead) {}

    /** Upstream {@code FileInfo} / {@code DirEntry} come from the schema package. */
    public record ReadResult(opencode.schema.Environment.FileInfo info, byte[] bytes) {}

    private static final long REMOTE_CHUNK_BYTES = 4L * 1024 * 1024;
    private static final long FIRST_CHUNK_BYTES = 256L * 1024;
    private static final int READS_AHEAD = 3;

    /** Upstream {@code isValidReadRange}. */
    public static boolean isValidReadRange(Range range) {
        return range.offset() >= 0 && range.length() >= 0;
    }

    /**
     * Upstream {@code FilesImpl}. Content operations follow final symlinks; metadata operations do not.
     */
    public interface FilesImpl {
        Effect<ReadResult, Object> read(String path, Range range);

        Effect<Void, Object> write(String path, byte[] bytes);

        /** Describes the path entry itself, so a final symlink is reported as {@code symlink}. */
        Effect<opencode.schema.Environment.FileInfo, Object> stat(String path);

        /** Follows a final symlink to the listed directory while preserving each entry's own type. */
        Effect<List<opencode.schema.Environment.DirEntry>, Object> list(String path);

        Effect<Void, Object> remove(String path);

        Effect<Void, Object> move(String from, String to);

        Effect<Void, Object> mkdir(String path);

        /** Adds bytes to the end of a file, creating it when missing. */
        Effect<Void, Object> append(String path, byte[] bytes);
    }

    /**
     * Upstream {@code Files}. The optional members ({@code realpath}, {@code stream}, {@code writeStream}) return
     * {@code null} when the backend does not support them.
     */
    public interface Files_ extends FilesImpl {
        default Effect<String, Object> realpath(String path) {
            return null;
        }

        default Stream<byte[], Object> stream(String path, StreamOptions options) {
            return null;
        }

        default Effect<Void, Object> writeStream(String path, Stream<byte[], Object> chunks) {
            return null;
        }
    }

    /** Upstream {@code typeFollowing}: derives a follow-stat kind. A dangling symlink fails with NotFound. */
    public static Effect<String, Object> typeFollowing(Files_ files, String path) {
        return files.stat(path).flatMap(info -> "symlink".equals(info.type())
                ? files.read(path, new Range(0, 0))
                        .map(result -> result.info().type())
                        .catchTag("Environment.WrongKind", error -> Effect.succeed(actualOf(error)))
                : Effect.succeed(info.type()));
    }

    private static String actualOf(Object error) {
        return String.valueOf(((effect4j.schema.TaggedErr) error).get("actual"));
    }

    /** Upstream {@code exists}: follows a final symlink, so a dangling symlink does not exist. */
    public static Effect<Boolean, Object> exists(Files_ files, String path) {
        return typeFollowing(files, path)
                .as(true)
                .catchTag("Environment.NotFound", error -> Effect.succeed(false));
    }

    /**
     * Upstream {@code paginate}: sequential reads of {@code chunkBytes} until a short read or the requested end.
     */
    public static Stream<byte[], Object> paginate(StreamOptions options, long chunkBytes,
            java.util.function.BiFunction<Long, Long, Effect<byte[], Object>> read) {
        long start = Math.max(0, options == null || options.offset() == null ? 0 : options.offset());
        long end = options == null || options.bytesToRead() == null
                ? Long.MAX_VALUE
                : start + Math.max(0, options.bytesToRead());
        if (end <= start) return Stream.empty();
        return Stream.paginateS(start, (Long offset) -> {
            long length = Math.min(chunkBytes, end - offset);
            return read.apply(offset, length).map(bytes -> {
                long next = offset + bytes.length;
                boolean done = bytes.length < length || next >= end;
                return new Stream.Page<byte[], Long>(
                        bytes.length > 0 ? List.of(bytes) : List.of(),
                        done ? Option.none() : Option.some(next));
            });
        });
    }

    /**
     * Upstream {@code readAhead}. PARTIAL: reads are issued sequentially (doubling up to the cap) rather than with
     * {@code READS_AHEAD} in flight, so the link-saturation behaviour is not reproduced.
     */
    public static Stream<byte[], Object> readAhead(StreamOptions options,
            java.util.function.BiFunction<Long, Long, Effect<byte[], Object>> read) {
        long start = Math.max(0, options == null || options.offset() == null ? 0 : options.offset());
        long end = options == null || options.bytesToRead() == null
                ? Long.MAX_VALUE
                : start + Math.max(0, options.bytesToRead());
        if (end <= start) return Stream.empty();
        long first = Math.min(FIRST_CHUNK_BYTES, end - start);
        return Stream.paginateS(new long[] {start, first}, (long[] st) -> {
            long offset = st[0];
            long length = Math.min(st[1], end - offset);
            return read.apply(offset, length).map(bytes -> {
                long next = offset + bytes.length;
                boolean done = bytes.length < length || next >= end;
                long size = Math.min(st[1] * 2, REMOTE_CHUNK_BYTES);
                return new Stream.Page<byte[], long[]>(
                        bytes.length > 0 ? List.of(bytes) : List.of(),
                        done ? Option.none() : Option.some(new long[] {next, size}));
            });
        });
    }

    /** Upstream {@code stream}: native handle stream when the backend has one, else chunked reads. */
    public static Stream<byte[], Object> stream(Files_ files, String path, StreamOptions options) {
        Stream<byte[], Object> native_ = files.stream(path, options);
        if (native_ != null) return native_;
        return paginate(options, REMOTE_CHUNK_BYTES, (offset, length) ->
                files.read(path, new Range(offset, length)).map(ReadResult::bytes));
    }
}
