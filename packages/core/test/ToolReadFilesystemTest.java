package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import opencode.core.environment.Files.Files_;
import opencode.core.environment.Files.Range;
import opencode.core.environment.Files.ReadResult;
import opencode.core.tool.ReadFilesystem;
import opencode.core.tool.ReadFilesystem.BinaryFileError;
import opencode.core.tool.ReadFilesystem.DirectoryOffsetError;
import opencode.core.tool.ReadFilesystem.MediaIngestLimitError;
import opencode.core.tool.ReadFilesystem.PageInput;
import opencode.core.tool.plugin.Read;
import opencode.schema.Environment.DirEntry;
import opencode.schema.Environment.FileInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Port of core/test/tool-read-filesystem.test.ts. Upstream's describes are "ReadToolFileSystem scan ranges",
 * "ReadTool text serialization" and "ReadToolFileSystem"; the titles below keep them verbatim.
 *
 * <p>Upstream builds a node-platform environment on a real temp directory. Here {@link LocalFiles} is the same
 * behaviour on {@code java.nio}, and {@link Synthetic} is upstream's {@code synthetic(...)} helper. The shared
 * fixtures are nested here because the build compiles only the test classes named on the command line.
 */
@DisplayName("ReadToolFileSystem")
public final class ToolReadFilesystemTest {

    private static final int MIB = 1024 * 1024;

    // ---- fixtures -------------------------------------------------------------------------------------------------

    /** Upstream {@code Environment.NotFound}. */
    static TaggedErr notFound(String path) {
        return new TaggedErr("Environment.NotFound", new Rec(Map.of("path", path)), null);
    }

    /** Upstream {@code Environment.WrongKind}. */
    static TaggedErr wrongKind(String path, String actual) {
        return new TaggedErr("Environment.WrongKind", new Rec(Map.of("path", path, "actual", actual)), null);
    }

    /**
     * The local files backend on {@code java.nio}. Content operations follow symlinks, list keeps each entry's own type.
     * {@link #ranges} records every {@code read} call (the upstream {@code tracked} wrapper in one test).
     */
    static final class LocalFiles implements Files_ {
        final List<Range> ranges = new ArrayList<>();

        @Override
        public Effect<ReadResult, Object> read(String path, Range range) {
            return Effect.suspend(() -> {
                ranges.add(range);
                Path file = Paths.get(path);
                if (!Files.exists(file)) return Effect.fail(notFound(path));
                if (Files.isDirectory(file)) return Effect.fail(wrongKind(path, "directory"));
                try {
                    FileInfo info = new FileInfo("file", Files.size(file), 0);
                    if (range == null) return Effect.succeed(new ReadResult(info, Files.readAllBytes(file)));
                    try (SeekableByteChannel channel = Files.newByteChannel(file)) {
                        long size = channel.size();
                        long from = Math.min(range.offset(), size);
                        long to = Math.min(range.offset() + range.length(), size);
                        channel.position(from);
                        ByteBuffer buffer = ByteBuffer.allocate((int) (to - from));
                        while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                            // keep reading until the window is full or the file ends
                        }
                        return Effect.succeed(new ReadResult(info, buffer.array()));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        @Override
        public Effect<Void, Object> write(String path, byte[] bytes) {
            return Effect.suspend(() -> {
                try {
                    Path file = Paths.get(path);
                    if (file.getParent() != null) Files.createDirectories(file.getParent());
                    Files.write(file, bytes);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return Effect.succeed(null);
            });
        }

        @Override
        public Effect<FileInfo, Object> stat(String path) {
            return Effect.suspend(() -> {
                Path entry = Paths.get(path);
                if (Files.isSymbolicLink(entry)) return Effect.succeed(new FileInfo("symlink", 0, 0));
                if (!Files.exists(entry)) return Effect.fail(notFound(path));
                if (Files.isDirectory(entry)) return Effect.succeed(new FileInfo("directory", 0, 0));
                try {
                    return Effect.succeed(new FileInfo("file", Files.size(entry), 0));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        @Override
        public Effect<List<DirEntry>, Object> list(String path) {
            return Effect.suspend(() -> {
                Path dir = Paths.get(path);
                if (!Files.exists(dir)) return Effect.fail(notFound(path));
                if (!Files.isDirectory(dir)) return Effect.fail(wrongKind(path, "file"));
                List<DirEntry> entries = new ArrayList<>();
                try (Stream<Path> children = Files.list(dir)) {
                    for (Path child : (Iterable<Path>) children::iterator) {
                        String type = Files.isSymbolicLink(child) ? "symlink"
                                : Files.isDirectory(child) ? "directory"
                                : Files.isRegularFile(child) ? "file" : "other";
                        entries.add(new DirEntry(child.getFileName().toString(), type));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return Effect.succeed(entries);
            });
        }

        @Override
        public Effect<Void, Object> remove(String path) {
            throw new UnsupportedOperationException("remove: not used by the read tests");
        }

        @Override
        public Effect<Void, Object> move(String from, String to) {
            throw new UnsupportedOperationException("move: not used by the read tests");
        }

        @Override
        public Effect<Void, Object> mkdir(String path) {
            return Effect.suspend(() -> {
                try {
                    Files.createDirectories(Paths.get(path));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return Effect.succeed(null);
            });
        }

        @Override
        public Effect<Void, Object> append(String path, byte[] bytes) {
            throw new UnsupportedOperationException("append: not used by the read tests");
        }
    }

    /** Upstream {@code synthetic(size, slice, maximum)}: a file whose bytes come from a function, recording each range. */
    static final class Synthetic implements Files_ {
        final long size;
        final BiFunction<Long, Long, byte[]> slice;
        final long maximum;
        final List<long[]> calls = new ArrayList<>();

        Synthetic(long size, BiFunction<Long, Long, byte[]> slice, long maximum) {
            this.size = size;
            this.slice = slice;
            this.maximum = maximum;
        }

        @Override
        public Effect<ReadResult, Object> read(String path, Range range) {
            return Effect.sync(() -> {
                if (range == null) throw new IllegalStateException("Expected a range read");
                calls.add(new long[] {range.offset(), range.length()});
                long length = Math.min(Math.min(range.length(), maximum), size - range.offset());
                return new ReadResult(new FileInfo("file", size, 0), slice.apply(range.offset(), length));
            });
        }

        @Override
        public Effect<Void, Object> write(String path, byte[] bytes) {
            throw new UnsupportedOperationException("write: synthetic files are read-only");
        }

        @Override
        public Effect<FileInfo, Object> stat(String path) {
            throw new UnsupportedOperationException("stat: synthetic files are read-only");
        }

        @Override
        public Effect<List<DirEntry>, Object> list(String path) {
            throw new UnsupportedOperationException("list: synthetic files are read-only");
        }

        @Override
        public Effect<Void, Object> remove(String path) {
            throw new UnsupportedOperationException("remove: synthetic files are read-only");
        }

        @Override
        public Effect<Void, Object> move(String from, String to) {
            throw new UnsupportedOperationException("move: synthetic files are read-only");
        }

        @Override
        public Effect<Void, Object> mkdir(String path) {
            throw new UnsupportedOperationException("mkdir: synthetic files are read-only");
        }

        @Override
        public Effect<Void, Object> append(String path, byte[] bytes) {
            throw new UnsupportedOperationException("append: synthetic files are read-only");
        }
    }

    /** Upstream {@code readToolFileSystem.read(files, absolute(path), resource, page)} for a page. */
    static ReadFilesystem.Result readPage(Files_ files, String file, String resource, PageInput page) {
        return Eff.await(ReadFilesystem.read(files, file, resource, page));
    }

    /** Upstream {@code yield* files.writeFile(path, bytes)}. */
    static void put(Files_ files, String file, byte[] bytes) {
        Eff.await(files.write(file, bytes));
    }

    /** The error of a read that must fail (upstream {@code Effect.flip}). */
    static Object readError(Files_ files, String file, String resource, PageInput page) {
        return T.fail(ReadFilesystem.read(files, file, resource, page));
    }

    static String tagOf(Object error) {
        return error instanceof Tagged tagged ? tagged._tag() : null;
    }

    static Map<String, Object> text(String content, int offset, int lineCount) {
        return Map.of("type", "text", "content", content, "offset", offset, "lineCount", lineCount);
    }

    static Map<String, Object> text(String content, int offset, int lineCount, int next) {
        return Map.of("type", "text", "content", content, "offset", offset, "lineCount", lineCount, "next", next);
    }

    static byte[] hex(String value) {
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(value.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static String padEnd(String value, int length, char fill) {
        StringBuilder out = new StringBuilder(value);
        while (out.length() < length) out.append(fill);
        return out.toString();
    }

    /** JavaScript {@code split("\n")}: keeps trailing empty pieces. */
    static List<String> lines(String value) {
        return Arrays.asList(value.split("\n", -1));
    }

    /** Upstream {@code expected(from, to)} helpers: {@code "<n>: <line>"} for the given 1-based line range. */
    static List<String> expectedLines(List<String> lines, int from, int to) {
        List<String> out = new ArrayList<>();
        for (int n = from; n <= to; n++) out.add(n + ": " + lines.get(n - 1));
        return out;
    }

    static List<String> expectedLines(List<String> lines, int from) {
        return expectedLines(lines, from, lines.size());
    }

    static List<String> concat(List<String> head, List<String> tail) {
        List<String> out = new ArrayList<>(head);
        out.addAll(tail);
        return out;
    }

    /** Upstream {@code read(name, content, page)} helper: writes a file in the temp directory and lists the model lines. */
    static List<String> modelLines(LocalFiles files, Tmp.Dir dir, String name, String content, PageInput page) {
        Path file = dir.write(name, content);
        return lines(String.valueOf(Read.toModelContent(name, page.offset(), readPage(files, file.toString(), name, page))));
    }

    static String abs(Path path) {
        return path.toString();
    }

    // ---- ReadToolFileSystem scan ranges ----------------------------------------------------------------------------

    static final String SCAN_LINE = "x".repeat(127) + "\n";

    /** The bytes of the 128-byte repeating line starting at absolute offset {@code offset}. */
    static byte[] scanSlice(long offset, long length) {
        byte[] out = new byte[(int) length];
        byte[] line = SCAN_LINE.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < length; i++) out[i] = line[(int) ((offset + i) % 128)];
        return out;
    }

    record ScanSample(PageInput page, int offset, int lines, Integer next, int calls) {}

    @TestFactory
    @DisplayName("counts reads on a 20 MiB file at offset")
    Stream<DynamicTest> countsReadsOnA20MiBFileAtOffset() {
        List<ScanSample> samples = List.of(
                new ScanSample(new PageInput(163_741, 10), 163_741, 10, 163_751, 7),
                new ScanSample(new PageInput(-100, null), 163_741, 100, null, 7),
                new ScanSample(new PageInput(163_841, null), 163_741, 100, null, 7),
                new ScanSample(new PageInput(1, 10), 1, 10, 11, 1));
        return samples.stream().map(sample -> DynamicTest.dynamicTest(
                "counts reads on a 20 MiB file at offset " + sample.page().offset(), () -> T.live(() -> {
                    Synthetic file = new Synthetic(20L * MIB, (offset, length) -> scanSlice(offset, length),
                            Long.MAX_VALUE);
                    ReadFilesystem.Result result = readPage(file, "/synthetic.txt", "synthetic.txt", sample.page());
                    String content = String.join("\n", java.util.Collections.nCopies(sample.lines(), "x".repeat(127)));
                    Map<String, Object> expected = sample.next() == null
                            ? text(content, sample.offset(), sample.lines())
                            : text(content, sample.offset(), sample.lines(), sample.next());
                    expect(result.toMap()).toEqual(expected);
                    expect(file.calls).toHaveLength(sample.calls());
                    expect(file.calls.get(0)[0]).toBe(0L);
                    expect(file.calls.get(0)[1]).toBe(256L * 1024);
                    expect(file.calls.stream().allMatch(call -> call[1] <= 4L * MIB)).toBe(true);
                    return null;
                })));
    }

    @Test
    @DisplayName("bounds reads to 256 KiB after reaching the requested page")
    void boundsReadsTo256KiBAfterReachingTheRequestedPage() {
        T.live(() -> {
            long boundary = (long) (1.25 * MIB);
            Synthetic file = new Synthetic(boundary + 2 * 256 * 1024 + 5, (offset, length) -> {
                byte[] bytes = new byte[(int) (long) length];
                Arrays.fill(bytes, (byte) 'x');
                if (offset < boundary && offset + length >= boundary) {
                    byte[] marker = "\none\n".getBytes(StandardCharsets.UTF_8);
                    for (int k = 0; k < marker.length; k++) {
                        long at = boundary - offset - 5 + k;
                        if (at >= 0 && at < bytes.length) bytes[(int) at] = marker[k];
                    }
                }
                return bytes;
            }, Long.MAX_VALUE);
            // Line 3 is too large for a page, so the page ends before it without reading the rest of it.
            expect(readPage(file, "/synthetic.txt", "synthetic.txt", new PageInput(2, 2)).toMap())
                    .toEqual(text("one", 2, 1, 3));
            // Once the scan reaches line 2 (after the 256 KiB + 1 MiB seek), later reads stay capped at 256 KiB.
            expect(file.calls.get(0)[1]).toBe(256L * 1024);
            expect(file.calls.get(1)[1]).toBe(1024L * 1024);
            expect(file.calls.subList(2, file.calls.size()).stream().allMatch(call -> call[1] <= 256L * 1024)).toBe(true);
            return null;
        });
    }

    @Test
    @DisplayName("keeps scan requests at least 256 KiB after a short read")
    void keepsScanRequestsAtLeast256KiBAfterAShortRead() {
        T.live(() -> {
            StringBuilder builder = new StringBuilder();
            builder.append("x\n".repeat(4_000)).append("target\n");
            byte[] content = builder.toString().getBytes(StandardCharsets.UTF_8);
            Synthetic file = new Synthetic(content.length,
                    (offset, length) -> Arrays.copyOfRange(content, (int) (long) offset,
                            (int) Math.min(content.length, offset + length)), 1_024);
            expect(readPage(file, "/synthetic.txt", "synthetic.txt", new PageInput(4_001, 1)).toMap())
                    .toEqual(text("target", 4_001, 1));
            // Every non-EOF scan read requests the remaining file (never shrinking to 4 KiB after a 1 KiB short read).
            expect(file.calls.stream().allMatch(call -> call[0] + call[1] == content.length
                    || call[1] >= 256L * 1024)).toBe(true);
            return null;
        });
    }

    // ---- ReadTool text serialization --------------------------------------------------------------------------------

    record SerializationCase(String name, String content, PageInput page, Map<String, Object> output, String model) {}

    static final List<SerializationCase> SERIALIZATION_CASES = List.of(
            new SerializationCase("reads a partial GIF signature as text", "GIF8 is text", new PageInput(null, null),
                    text("GIF8 is text", 1, 1), "Read file lines.txt, lines 1-1\n1: GIF8 is text"),
            new SerializationCase("preserves a selected trailing blank line before continuation", "alpha\n\nomega\n",
                    new PageInput(1, 2), text("alpha\n", 1, 2, 3),
                    "Read file lines.txt, lines 1-2\n1: alpha\n2: \n[Output truncated. Continue reading with offset: 3]"),
            new SerializationCase("preserves multiple selected trailing blank lines at a noninitial offset",
                    "before\nalpha\n\n\nomega\n", new PageInput(2, 3), text("alpha\n\n", 2, 3, 5),
                    "Read file lines.txt, lines 2-4\n2: alpha\n3: \n4: \n[Output truncated. Continue reading with offset: 5]"),
            new SerializationCase("preserves a selected trailing blank line at EOF", "alpha\n\n", new PageInput(null, 2),
                    text("alpha\n", 1, 2), "Read file lines.txt, lines 1-2\n1: alpha\n2: "),
            new SerializationCase("preserves internal blank lines in a page", "alpha\n\nomega\n", new PageInput(null, 3),
                    text("alpha\n\nomega", 1, 3), "Read file lines.txt, lines 1-3\n1: alpha\n2: \n3: omega"),
            new SerializationCase("preserves continuation for a nonblank page", "alpha\n\nomega\n", new PageInput(null, 1),
                    text("alpha", 1, 1, 2),
                    "Read file lines.txt, lines 1-1\n1: alpha\n[Output truncated. Continue reading with offset: 2]"),
            new SerializationCase("strips only the terminal file newline in a whole-file read", "alpha\n\n",
                    new PageInput(null, null), text("alpha\n\n", 1, 2), "Read file lines.txt, lines 1-2\n1: alpha\n2: "),
            new SerializationCase("does not add a line for a whole-file terminal newline", "alpha\n",
                    new PageInput(null, null), text("alpha\n", 1, 1), "Read file lines.txt, lines 1-1\n1: alpha"),
            new SerializationCase("preserves a whole-file read without a terminal newline", "alpha",
                    new PageInput(null, null), text("alpha", 1, 1), "Read file lines.txt, lines 1-1\n1: alpha"),
            new SerializationCase("preserves empty whole-file output", "", new PageInput(null, null),
                    text("", 1, 0), "Read file lines.txt, 0 lines"),
            new SerializationCase("preserves empty-file page output", "", new PageInput(null, 2), text("", 1, 0),
                    "Read file lines.txt, 0 lines"),
            new SerializationCase("numbers the only blank line in a newline-only file", "\n", new PageInput(null, 1),
                    text("", 1, 1), "Read file lines.txt, lines 1-1\n1: "),
            new SerializationCase("keeps the newline of a whole newline-only file", "\n", new PageInput(null, null),
                    text("\n", 1, 1), "Read file lines.txt, lines 1-1\n1: "),
            new SerializationCase("numbers a single blank line before continuation", "alpha\n\nomega\n",
                    new PageInput(2, 1), text("", 2, 1, 3),
                    "Read file lines.txt, lines 2-2\n2: \n[Output truncated. Continue reading with offset: 3]"),
            new SerializationCase("counts the last blank line when an offset is past EOF", "alpha\n\n",
                    new PageInput(9, 1), text("", 2, 1),
                    "Read file lines.txt, lines 2-2 (offset 9 is past the end; the file has 2 lines)\n2: "));

    @TestFactory
    @DisplayName("ReadTool text serialization")
    Stream<DynamicTest> readToolTextSerialization() {
        return SERIALIZATION_CASES.stream().map(input -> DynamicTest.dynamicTest(input.name(), () -> T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Path file = dir.write("lines.txt", input.content());
                ReadFilesystem.Result result = readPage(files, abs(file), "lines.txt", input.page());
                expect(result.toMap()).toEqual(input.output());
                expect(String.valueOf(Read.toModelContent("lines.txt", input.page().offset(), result)))
                        .toBe(input.model());
            }
            return null;
        })));
    }

    // ---- ReadToolFileSystem -----------------------------------------------------------------------------------------

    @Test
    @DisplayName("applies the default line limit to small files at physical line boundaries")
    void appliesTheDefaultLineLimitToSmallFilesAtPhysicalLineBoundaries() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.resolve("dense.txt"));
                String prefix = "x\r\n".repeat(1_999);
                for (String ending : List.of("last", "last\n", "last\r\n", "\n")) {
                    String content = prefix + ending;
                    put(files, file, content.getBytes(StandardCharsets.UTF_8));
                    expect(readPage(files, file, "dense.txt", PageInput.NONE).toMap())
                            .toEqual(text(content, 1, 2_000));
                }

                put(files, file, (prefix + "\r\nlast").getBytes(StandardCharsets.UTF_8));
                ReadFilesystem.Result page = readPage(files, file, "dense.txt", PageInput.NONE);
                expect(page.toMap()).toEqual(text("x\n".repeat(1_999), 1, 2_000, 2_001));
                expect(String.valueOf(Read.toModelContent("dense.txt", null, page)))
                        .toEndWith("2000: \n[Output truncated. Continue reading with offset: 2001]");
                expect(readPage(files, file, "dense.txt", new PageInput(2_001, null)).toMap())
                        .toEqual(text("last", 2_001, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("applies the byte limit to the returned content of small files")
    void appliesTheByteLimitToTheReturnedContentOfSmallFiles() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.resolve("bytes.txt"));
                String exact = ("é".repeat(799) + "x\n").repeat(32);
                put(files, file, exact.getBytes(StandardCharsets.UTF_8));
                expect(readPage(files, file, "bytes.txt", PageInput.NONE).toMap()).toEqual(text(exact, 1, 32));

                // Each invalid byte decodes to a three-byte replacement character.
                byte[] invalid = (("ÿ".repeat(1_000) + "\n").repeat(25)).getBytes(StandardCharsets.ISO_8859_1);
                put(files, file, invalid);
                ReadFilesystem.Result page = readPage(files, file, "bytes.txt", PageInput.NONE);
                expect(page.toMap().get("type")).toBe("text");
                expect(page.toMap()).toMatchObject(Map.of("offset", 1, "lineCount", 17, "next", 18));
                expect(((ReadFilesystem.TextPage) page).content().getBytes(StandardCharsets.UTF_8).length)
                        .toBeLessThanOrEqual(50 * 1024);
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads extensionless and renamed GIFs as images")
    void readsExtensionlessAndRenamedGIFsAsImages() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                for (Object[] pair : new Object[][] {{"GIF87a", "pixel"}, {"GIF89a", "pixel.txt"}}) {
                    String version = (String) pair[0];
                    String name = (String) pair[1];
                    // 1x1 screen, black/white palette, one pixel and trailer.
                    byte[] bytes = concatBytes(version.getBytes(StandardCharsets.US_ASCII),
                            hex("01000100800000000000ffffff2c00000000010001000002024401003b"));
                    String file = abs(dir.resolve(name));
                    put(files, file, bytes);
                    ReadFilesystem.Result result = readPage(files, file, name, PageInput.NONE);
                    expect(result.toMap()).toEqual(Map.of("type", "media", "uri",
                            Paths.get(file).toUri().toString(), "mime", "image/gif", "name", name));
                    expect(Arrays.equals(((ReadFilesystem.Media) result).bytes(), bytes)).toBe(true);
                }
            }
            return null;
        });
    }

    static byte[] concatBytes(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Test
    @DisplayName("preserves the environment not-found error")
    void preservesTheEnvironmentNotFoundError() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                String file = abs(dir.path.resolve("missing.txt"));
                Object error = readError(new LocalFiles(), file, "missing.txt", PageInput.NONE);
                expect(tagOf(error)).toBe("Environment.NotFound");
            }
            return null;
        });
    }

    @Test
    @DisplayName("returns a listing when read reports a directory")
    void returnsAListingWhenReadReportsADirectory() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Files.createDirectories(dir.path.resolve("folder"));
                dir.write("file.txt", "hello");
                ReadFilesystem.Result result = readPage(files, abs(dir.path), "folder", PageInput.NONE);
                expect(result.toMap()).toEqual(Map.of("type", "directory", "entries", List.of("folder/", "file.txt")));
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads malformed UTF-8 lossily and still rejects null-byte binary content")
    void readsMalformedUTF8LossilyAndStillRejectsNullByteBinaryContent() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String binary = abs(dir.resolve("archive.dat"));
                String malformed = abs(dir.resolve("malformed.txt"));
                put(files, binary, new byte[] {0, 1, 2, 3});
                put(files, malformed, new byte[] {0x68, 0x69, (byte) 0x80});

                Object binaryError = readError(files, binary, "archive.dat", PageInput.NONE);
                ReadFilesystem.Result malformedResult = readPage(files, malformed, "malformed.txt", PageInput.NONE);

                expect(binaryError).toBeInstanceOf(BinaryFileError.class);
                expect(((BinaryFileError) binaryError).message()).toBe("Cannot read binary file: archive.dat");
                expect(malformedResult.toMap()).toEqual(text("hi�", 1, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads text despite a binary-associated extension")
    void readsTextDespiteABinaryAssociatedExtension() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("notes.docx", "plain text"));
                ReadFilesystem.Result result = readPage(files, file, "notes.docx", PageInput.NONE);
                expect(result.toMap()).toEqual(text("plain text", 1, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("lists unresolved symlinks, including broken and escaping links")
    void listsUnresolvedSymlinksIncludingBrokenAndEscapingLinks() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir(); Tmp.Dir outside = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Files.createDirectories(dir.path.resolve("folder"));
                dir.write("file.txt", "hello");
                Files.createSymbolicLink(dir.path.resolve("escape"), outside.path.resolve("target.txt"));
                Files.createSymbolicLink(dir.path.resolve("broken"), dir.path.resolve("missing.txt"));

                ReadFilesystem.Result result = readPage(files, abs(dir.path), "folder", PageInput.NONE);

                expect(result.toMap()).toEqual(Map.of("type", "directory", "entries",
                        List.of("folder/", "broken", "escape", "file.txt")));
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads a symlinked directory as a listing")
    void readsASymlinkedDirectoryAsAListing() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Path target = dir.path.resolve("target");
                Path link = dir.path.resolve("link");
                Files.createDirectories(target);
                dir.write("target/file.txt", "hello");
                Files.createSymbolicLink(link, target);

                ReadFilesystem.Result result = readPage(files, abs(link), "link", PageInput.NONE);

                expect(result.toMap()).toEqual(Map.of("type", "directory", "entries", List.of("file.txt")));
            }
            return null;
        });
    }

    @Test
    @DisplayName("returns the last lines when the offset is past the end")
    void returnsTheLastLinesWhenTheOffsetIsPastTheEnd() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                List<String> long_ = new ArrayList<>();
                for (int index = 0; index < 1_800; index++) long_.add(padEnd(String.valueOf(index + 1), 1_000, 'x'));

                expect(modelLines(files, dir, "short.txt", "one\ntwo\nthree\nfour\nfive\n", new PageInput(9, 2)))
                        .toEqual(List.of("Read file short.txt, lines 4-5 (offset 9 is past the end; the file has 5 lines)",
                                "4: four", "5: five"));
                expect(modelLines(files, dir, "empty.txt", "", new PageInput(5, null)))
                        .toEqual(List.of("Read file empty.txt, 0 lines (offset 5 is past the end; the file has 0 lines)"));
                // The 50 KB cap keeps the last 51 of 100 tail lines, still ending at the last line.
                List<String> tail = modelLines(files, dir, "long.txt", String.join("\n", long_), new PageInput(2_000, 2_000));
                expect(List.of(tail.get(0), tail.get(tail.size() - 1))).toEqual(List.of(
                        "Read file long.txt, lines 1750-1800 (offset 2000 is past the end; the file has 1800 lines)",
                        "1800: " + long_.get(long_.size() - 1)));
            }
            return null;
        });
    }

    @Test
    @DisplayName("returns the last lines of a file larger than the first chunk when the offset is past the end")
    void returnsTheLastLinesOfAFileLargerThanTheFirstChunkWhenTheOffsetIsPastTheEnd() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                List<String> lines = new ArrayList<>();
                for (int index = 0; index < 3_000; index++) lines.add(padEnd(String.valueOf(index + 1), 100, 'x'));
                String joined = String.join("\n", lines);

                expect(modelLines(files, dir, "lf.txt", joined + "\n", new PageInput(5_000, null)))
                        .toEqual(concat(List.of(
                                "Read file lf.txt, lines 2901-3000 (offset 5000 is past the end; the file has 3000 lines)"),
                                expectedLines(lines, 2_901)));
                expect(modelLines(files, dir, "unterminated.txt", joined, new PageInput(3_001, null)))
                        .toEqual(concat(List.of(
                                "Read file unterminated.txt, lines 2901-3000 (offset 3001 is past the end; the file has 3000 lines)"),
                                expectedLines(lines, 2_901)));
                expect(modelLines(files, dir, "crlf.txt", String.join("\r\n", lines) + "\r\n", new PageInput(3_001, 5)))
                        .toEqual(concat(List.of(
                                "Read file crlf.txt, lines 2996-3000 (offset 3001 is past the end; the file has 3000 lines)"),
                                expectedLines(lines, 2_996)));
                expect(modelLines(files, dir, "crlf-unterminated.txt", String.join("\r\n", lines), new PageInput(4_000, 1)))
                        .toEqual(concat(List.of(
                                "Read file crlf-unterminated.txt, lines 3000-3000 (offset 4000 is past the end; the file has 3000 lines)"),
                                expectedLines(lines, 3_000)));

                // A mid-file byte order mark is line content, not a decoder signature.
                List<String> marked = new ArrayList<>(lines);
                marked.set(2_900, "﻿" + lines.get(2_900));
                expect(modelLines(files, dir, "bom.txt", String.join("\n", marked), new PageInput(3_001, null)).get(1))
                        .toBe("2901: ﻿" + lines.get(2_900));

                List<String> huge = modelLines(files, dir, "huge-last.txt",
                        String.join("\n", lines.subList(0, 10)) + "\n" + "z".repeat(300 * 1024), new PageInput(12, null));
                expect(huge).toEqual(List.of(
                        "Read file huge-last.txt, line 11 (offset 12 is past the end; the file has 11 lines)",
                        "11: [line 11 is 300 KB; only its first 2,000 characters are shown below]",
                        "z".repeat(2_000)));

                // Each line is 3001 bytes with its separator, so 17 of them fit in the 50 KB cap.
                List<String> wide = new ArrayList<>();
                for (int index = 0; index < 200; index++) wide.add(padEnd(String.valueOf(index + 1), 3_000, 'w'));
                List<String> capped = modelLines(files, dir, "wide.txt", String.join("\n", wide) + "\n", new PageInput(201, null));
                expect(capped.get(0)).toBe("Read file wide.txt, lines 184-200 (offset 201 is past the end; the file has 200 lines)");
                expect(capped.subList(1, capped.size())).toEqual(expectedLines(wide, 184));

                // Matches whole-file reads: a null byte anywhere in the file rejects a past-end read.
                byte[] early = joined.getBytes(StandardCharsets.UTF_8);
                early[10] = 0;
                String earlyPath = abs(dir.write("early-nul.txt", ""));
                put(files, earlyPath, early);
                Object binary = readError(files, earlyPath, "early-nul.txt", new PageInput(3_001, null));
                expect(binary).toBeInstanceOf(BinaryFileError.class);
            }
            return null;
        });
    }

    @Test
    @DisplayName("starts a negative offset that many lines before the end")
    void startsANegativeOffsetThatManyLinesBeforeTheEnd() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String small = "one\ntwo\nthree\nfour\nfive\n";

                expect(modelLines(files, dir, "small.txt", small, new PageInput(-3, null)))
                        .toEqual(List.of("Read file small.txt, lines 3-5", "3: three", "4: four", "5: five"));
                expect(modelLines(files, dir, "all.txt", small, new PageInput(-50, null)))
                        .toEqual(List.of("Read file all.txt, lines 1-5", "1: one", "2: two", "3: three", "4: four", "5: five"));
                expect(modelLines(files, dir, "limited.txt", small, new PageInput(-4, 2)))
                        .toEqual(List.of("Read file limited.txt, lines 2-3", "2: two", "3: three",
                                "[Output truncated. Continue reading with offset: 4]"));
                expect(modelLines(files, dir, "crlf.txt", "one\r\ntwo\r\nthree\r\n", new PageInput(-2, null)))
                        .toEqual(List.of("Read file crlf.txt, lines 2-3", "2: two", "3: three"));
                expect(modelLines(files, dir, "unterminated.txt", "one\ntwo\nthree", new PageInput(-1, null)))
                        .toEqual(List.of("Read file unterminated.txt, lines 3-3", "3: three"));
                expect(modelLines(files, dir, "empty.txt", "", new PageInput(-5, null)))
                        .toEqual(List.of("Read file empty.txt, 0 lines"));
            }
            return null;
        });
    }

    @Test
    @DisplayName("starts a negative offset from the end of a file larger than the first chunk")
    void startsANegativeOffsetFromTheEndOfAFileLargerThanTheFirstChunk() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                List<String> lines = new ArrayList<>();
                for (int index = 0; index < 3_000; index++) lines.add(padEnd(String.valueOf(index + 1), 100, 'x'));
                String joined = String.join("\n", lines);

                expect(modelLines(files, dir, "lf.txt", joined + "\n", new PageInput(-50, null)))
                        .toEqual(concat(List.of("Read file lf.txt, lines 2951-3000"), expectedLines(lines, 2_951)));
                expect(modelLines(files, dir, "window.txt", joined + "\n", new PageInput(-50, 10)))
                        .toEqual(concat(concat(List.of("Read file window.txt, lines 2951-2960"),
                                expectedLines(lines, 2_951, 2_960)),
                                List.of("[Output truncated. Continue reading with offset: 2961]")));
                expect(modelLines(files, dir, "crlf.txt", String.join("\r\n", lines), new PageInput(-3, null)))
                        .toEqual(concat(List.of("Read file crlf.txt, lines 2998-3000"), expectedLines(lines, 2_998)));
                // 3000 lines of 101 bytes exceed the 50 KB cap, so reading from line 1 stops after 506 like any read.
                List<String> whole = modelLines(files, dir, "whole.txt", joined + "\n", new PageInput(-5_000, null));
                expect(List.of(whole.get(0), whole.get(whole.size() - 2), whole.get(whole.size() - 1))).toEqual(List.of(
                        "Read file whole.txt, lines 1-506",
                        "506: " + lines.get(505),
                        "[Output truncated. Continue reading with offset: 507]"));
                // Each line is 3001 bytes with its separator, so 17 of them fit in the 50 KB cap.
                List<String> wide = new ArrayList<>();
                for (int index = 0; index < 200; index++) wide.add(padEnd(String.valueOf(index + 1), 3_000, 'w'));
                List<String> clipped = modelLines(files, dir, "wide.txt", String.join("\n", wide) + "\n", new PageInput(-100, null));
                expect(List.of(clipped.get(0), clipped.get(clipped.size() - 1))).toEqual(List.of(
                        "Read file wide.txt, lines 101-117",
                        "[Output truncated. Continue reading with offset: 118]"));
                List<String> short_ = lines.subList(0, 10);
                List<String> huge = modelLines(files, dir, "huge.txt",
                        String.join("\n", short_) + "\n" + "z".repeat(300 * 1024), new PageInput(-20, null));
                expect(huge).toEqual(concat(concat(List.of("Read file huge.txt, lines 1-10"), expectedLines(lines, 1, 10)),
                        List.of("[Output truncated. Continue reading with offset: 11]")));
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads the end of a file many chunks long")
    void readsTheEndOfAFileManyChunksLong() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                // 60,000 lines of 51 bytes span 12 chunks.
                List<String> lines = new ArrayList<>();
                for (int index = 0; index < 60_000; index++) lines.add(padEnd(String.valueOf(index + 1), 50, 'x'));
                String content = String.join("\n", lines) + "\n";

                expect(modelLines(files, dir, "negative.txt", content, new PageInput(-5, null)))
                        .toEqual(concat(List.of("Read file negative.txt, lines 59996-60000"), expectedLines(lines, 59_996)));
                expect(modelLines(files, dir, "past.txt", content, new PageInput(70_000, 3)))
                        .toEqual(concat(List.of(
                                "Read file past.txt, lines 59998-60000 (offset 70000 is past the end; the file has 60000 lines)"),
                                expectedLines(lines, 59_998)));
                expect(modelLines(files, dir, "deep.txt", content, new PageInput(45_000, 2)))
                        .toEqual(concat(concat(List.of("Read file deep.txt, lines 45000-45001"),
                                expectedLines(lines, 45_000, 45_001)),
                                List.of("[Output truncated. Continue reading with offset: 45002]")));
                // Far from the end, a negative offset still reads from the line it counts back to.
                expect(modelLines(files, dir, "far.txt", content, new PageInput(-10_000, 3)))
                        .toEqual(concat(concat(List.of("Read file far.txt, lines 50001-50003"),
                                expectedLines(lines, 50_001, 50_003)),
                                List.of("[Output truncated. Continue reading with offset: 50004]")));

                // A null byte in an earlier scanned chunk still marks the file as binary.
                byte[] early = content.getBytes(StandardCharsets.UTF_8);
                early[10] = 0;
                String earlyPath = abs(dir.write("early-nul.txt", ""));
                put(files, earlyPath, early);
                expect(readError(files, earlyPath, "early-nul.txt", new PageInput(-5, null)))
                        .toBeInstanceOf(BinaryFileError.class);
                expect(readError(files, earlyPath, "early-nul-past.txt", new PageInput(70_000, null)))
                        .toBeInstanceOf(BinaryFileError.class);
            }
            return null;
        });
    }

    @Test
    @DisplayName("rejects a negative offset for a directory")
    void rejectsANegativeOffsetForADirectory() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                dir.write("a.txt", "a\n");
                Object error = readError(new LocalFiles(), abs(dir.path), "src", new PageInput(-1, null));
                expect(error).toBeInstanceOf(DirectoryOffsetError.class);
                expect(((DirectoryOffsetError) error).message())
                        .toBe("A negative offset only works for files, and src is a directory");
            }
            return null;
        });
    }

    @Test
    @DisplayName("pages text with one-based offsets")
    void pagesTextWithOneBasedOffsets() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("lines.txt", "one\r\ntwo\nthree"));
                ReadFilesystem.Result result = readPage(files, file, "lines.txt", new PageInput(2, 1));
                expect(result.toMap()).toEqual(text("two", 2, 1, 3));
            }
            return null;
        });
    }

    @Test
    @DisplayName("returns long lines whole and a line too large for a page alone")
    void returnsLongLinesWholeAndALineTooLargeForAPageAlone() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.path.resolve("long.txt"));
                String longLine = "a".repeat(1_999) + "😀tail";
                put(files, file, longLine.getBytes(StandardCharsets.UTF_8));

                ReadFilesystem.Result result = readPage(files, file, "long.txt", new PageInput(null, 1));
                expect(result.toMap()).toEqual(text(longLine, 1, 1));

                put(files, file, ("one\n" + "z".repeat(60 * 1024) + "\nthree\n").getBytes(StandardCharsets.UTF_8));
                expect(readPage(files, file, "long.txt", new PageInput(2, null)).toMap()).toEqual(Map.of(
                        "type", "text", "content", "", "offset", 2, "lineCount", 0, "next", 3,
                        "oversized", Map.of("line", 2, "bytes", 60 * 1024, "excerpt", "z".repeat(2_000))));
            }
            return null;
        });
    }

    @Test
    @DisplayName("enforces line and byte budgets with continuation offsets")
    void enforcesLineAndByteBudgetsWithContinuationOffsets() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                List<String> numbers = new ArrayList<>();
                for (int index = 0; index < 2_001; index++) numbers.add(String.valueOf(index));
                List<String> as = new ArrayList<>();
                for (int index = 0; index < 200; index++) as.add("a".repeat(2_000));
                String linesFile = abs(dir.write("many-lines.txt", String.join("\n", numbers)));
                String bytesFile = abs(dir.write("many-bytes.txt", String.join("\n", as)));

                ReadFilesystem.Result lines = readPage(files, linesFile, "many-lines.txt", new PageInput(null, 2_000));
                files.ranges.clear();
                ReadFilesystem.Result bytes = readPage(files, bytesFile, "many-bytes.txt", PageInput.NONE);

                expect(lines.toMap()).toMatchObject(Map.of("type", "text", "lineCount", 2_000, "next", 2_001));
                expect(((ReadFilesystem.TextPage) lines).content().split("\n", -1).length).toBe(2_000);
                expect(bytes.toMap()).toMatchObject(Map.of("type", "text", "lineCount", 25, "next", 26));
                expect(((ReadFilesystem.TextPage) bytes).content().getBytes(StandardCharsets.UTF_8).length)
                        .toBeLessThanOrEqual(ReadFilesystem.MAX_READ_BYTES);
                expect(files.ranges).toEqual(List.of(new Range(0, 256L * 1024)));
            }
            return null;
        });
    }

    @Test
    @DisplayName("sorts and pages directory entries")
    void sortsAndPagesDirectoryEntries() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Files.createDirectories(dir.path.resolve("z"));
                Files.createDirectories(dir.path.resolve("a"));
                dir.write("b.txt", "");

                ReadFilesystem.Result result = readPage(files, abs(dir.path), "folder", new PageInput(2, 1));

                expect(result.toMap()).toEqual(Map.of("type", "directory", "entries", List.of("z/"), "next", 3));
            }
            return null;
        });
    }

    @Test
    @DisplayName("stops checking for null bytes after the requested page")
    void stopsCheckingForNullBytesAfterTheRequestedPage() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.path.resolve("nul.txt"));
                byte[] content = concatBytes("one\n".getBytes(StandardCharsets.UTF_8), new byte[] {0});
                put(files, file, content);

                ReadFilesystem.Result result = readPage(files, file, "nul.txt", new PageInput(null, 1));

                expect(result.toMap()).toEqual(text("one", 1, 1, 2));
            }
            return null;
        });
    }

    @Test
    @DisplayName("ignores a NUL after a chunked page but rejects it for a past-end offset")
    void ignoresANULAfterAChunkedPageButRejectsItForAPastEndOffset() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("nul.txt", "x".repeat(256 * 1024) + "\nselected\n\0\ntail"));
                for (int offset : new int[] {2, -3}) {
                    expect(readPage(files, file, "nul.txt", new PageInput(offset, 1)).toMap())
                            .toEqual(text("selected", 2, 1, 3));
                }
                expect(readError(files, file, "nul.txt", new PageInput(5, 1)))
                        .toBeInstanceOf(BinaryFileError.class);
            }
            return null;
        });
    }

    @Test
    @DisplayName("keeps a split byte order mark in a past-end tail and strips it at a negative offset")
    void keepsASplitByteOrderMarkInAPastEndTailAndStripsItAtANegativeOffset() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                // The first byte of the three-byte UTF-8 mark is the last byte of the first chunk.
                String file = abs(dir.write("marked.txt", "x".repeat(256 * 1024 - 2) + "\n﻿selected"));
                expect(readPage(files, file, "marked.txt", new PageInput(3, 1)).toMap())
                        .toEqual(text("﻿selected", 2, 1));
                expect(readPage(files, file, "marked.txt", new PageInput(-1, 1)).toMap())
                        .toEqual(text("selected", 2, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("checks skipped lines for null bytes")
    void checksSkippedLinesForNullBytes() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.path.resolve("nul-prefix.txt"));
                put(files, file, new byte[] {'o', 'n', 'e', 0, 10, 't', 'w', 'o', 10});

                Object error = readError(files, file, "nul-prefix.txt", new PageInput(2, 1));

                expect(error).toBeInstanceOf(BinaryFileError.class);
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads page two after fetching more than the first 256KB range")
    void readsPageTwoAfterFetchingMoreThanTheFirst256KBRange() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("large.txt", "a".repeat(300 * 1024) + "\nsecond\n"));
                ReadFilesystem.Result result = readPage(files, file, "large.txt", new PageInput(2, 1));
                expect(result.toMap()).toEqual(text("second", 2, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads after a newline at the first chunk boundary")
    void readsAfterANewlineAtTheFirstChunkBoundary() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("boundary.txt", "a".repeat(256 * 1024 - 1) + "\nsecond\n"));
                ReadFilesystem.Result result = readPage(files, file, "boundary.txt", new PageInput(2, 1));
                expect(result.toMap()).toEqual(text("second", 2, 1));
            }
            return null;
        });
    }

    @Test
    @DisplayName("preserves the media ingestion limit message")
    void preservesTheMediaIngestionLimitMessage() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                Path file = dir.path.resolve("oversized.png");
                Files.write(file, new byte[] {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
                try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
                    raf.setLength(ReadFilesystem.MAX_MEDIA_INGEST_BYTES + 1);
                }

                Object error = readError(files, abs(file), "oversized.png", PageInput.NONE);

                expect(error).toBeInstanceOf(MediaIngestLimitError.class);
                expect(((MediaIngestLimitError) error).message()).toBe(
                        "Media exceeds " + ReadFilesystem.MAX_MEDIA_INGEST_BYTES + " byte ingestion limit: oversized.png");
            }
            return null;
        });
    }

    @Test
    @DisplayName("reads PDFs as bounded media")
    void readsPDFsAsBoundedMedia() {
        T.live(() -> {
            try (Tmp.Dir dir = Tmp.dir()) {
                LocalFiles files = new LocalFiles();
                String file = abs(dir.write("document.pdf", "%PDF-1.7\ncontent"));
                ReadFilesystem.Result result = readPage(files, file, "document.pdf", PageInput.NONE);
                expect(result.toMap()).toEqual(Map.of("type", "media", "uri", Paths.get(file).toUri().toString(),
                        "mime", "application/pdf", "name", "document.pdf"));
                expect(new String(((ReadFilesystem.Media) result).bytes(), StandardCharsets.UTF_8))
                        .toBe("%PDF-1.7\ncontent");
            }
            return null;
        });
    }
}
