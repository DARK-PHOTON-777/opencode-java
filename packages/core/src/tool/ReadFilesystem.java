package opencode.core.tool;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.schema.TaggedErr;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import opencode.core.Mime;
import opencode.core.environment.Files.Files_;
import opencode.core.environment.Files.Range;
import opencode.core.environment.Files.ReadResult;
import opencode.schema.Environment.DirEntry;
import opencode.util.Bom;
import opencode.util.TextBoundary;

/**
 * Port of core/src/tool/read-filesystem.ts (namespace {@code ReadToolFileSystem}). Reads a path from a files backend as
 * a text page, a directory listing or media. Every upstream {@code Effect} is an Effect here; a typed failure is the
 * tagged error value in {@code E = Object}, and the body runs in direct style ({@link Eff#await}).
 *
 * <p>Byte offsets are {@code long}; line numbers and counts are {@code int}. JSON-shaped results carry their keys through
 * {@code toMap()}, with absent optional keys left out (upstream {@code undefined}).
 */
public final class ReadFilesystem {
    private ReadFilesystem() {}

    public static final int MAX_READ_LINES = 2_000;
    public static final int MAX_READ_BYTES = 50 * 1024;
    public static final long MAX_MEDIA_INGEST_BYTES = 20L * 1024 * 1024;
    private static final int FIRST_CHUNK = 256 * 1024;
    private static final int MAX_SCAN_CHUNK = 4 * 1024 * 1024;
    private static final int TAIL_LINES = 100;
    public static final int EXCERPT_CHARS = 2_000;
    // Enough UTF-8 bytes for the excerpt, including a BOM and a partial code point at the end.
    private static final int EXCERPT_BYTES = 4 * (EXCERPT_CHARS + 1);
    public static final Set<String> MEDIA_MIMES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp",
            "application/pdf");

    private static final Collator COLLATOR = Collator.getInstance(Locale.ROOT);

    // ---- errors (upstream Schema.TaggedError classes) -------------------------------------------------------------

    /** Upstream {@code ReadTool.BinaryFileError}. */
    public record BinaryFileError(String resource) implements Tagged {
        @Override
        public String _tag() {
            return "ReadTool.BinaryFileError";
        }

        public String message() {
            return "Cannot read binary file: " + resource;
        }
    }

    /** Upstream {@code ReadTool.MediaIngestLimitError}. */
    public record MediaIngestLimitError(String resource, long maximumBytes) implements Tagged {
        @Override
        public String _tag() {
            return "ReadTool.MediaIngestLimitError";
        }

        public String message() {
            return "Media exceeds " + maximumBytes + " byte ingestion limit: " + resource;
        }
    }

    /** Upstream {@code ReadTool.PathKindError}; {@code expected} is "a file" or "a file or directory". */
    public record PathKindError(String resource, String expected) implements Tagged {
        @Override
        public String _tag() {
            return "ReadTool.PathKindError";
        }

        public String message() {
            return "Path is not " + expected + ": " + resource;
        }
    }

    /** Upstream {@code ReadTool.DirectoryOffsetError}. */
    public record DirectoryOffsetError(String resource) implements Tagged {
        @Override
        public String _tag() {
            return "ReadTool.DirectoryOffsetError";
        }

        public String message() {
            return "A negative offset only works for files, and " + resource + " is a directory";
        }
    }

    // ---- schemas and results -----------------------------------------------------------------------------------

    /** Upstream {@code PageInput}: both fields optional (null = undefined). */
    public record PageInput(Integer offset, Integer limit) {
        public static final PageInput NONE = new PageInput(null, null);
    }

    /** Upstream {@code OversizedLine}: a line with more bytes than a page holds; never returned whole. */
    public record OversizedLine(int line, int bytes, String excerpt) {
        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("line", line);
            map.put("bytes", bytes);
            map.put("excerpt", excerpt);
            return map;
        }
    }

    /** Upstream {@code read} result type {@code "text"}, with the internal {@code lineCount} and {@code oversized}. */
    public record TextPage(String content, int offset, int lineCount, Integer next, OversizedLine oversized)
            implements Result {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", "text");
            map.put("content", content);
            map.put("offset", offset);
            map.put("lineCount", lineCount);
            if (next != null) map.put("next", next);
            if (oversized != null) map.put("oversized", oversized.toMap());
            return map;
        }
    }

    /** Upstream {@code DirectoryContent}. */
    public record DirectoryContent(List<String> entries, Integer next) implements Result {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", "directory");
            map.put("entries", entries);
            if (next != null) map.put("next", next);
            return map;
        }
    }

    /**
     * Upstream {@code Media} (the output reference plus the bytes that travel beside it). {@code toMap} omits the bytes,
     * as the upstream {@code Output} schema does.
     */
    public record Media(String uri, String mime, String name, byte[] bytes) implements Result {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", "media");
            map.put("uri", uri);
            map.put("mime", mime);
            map.put("name", name);
            return map;
        }
    }

    /** The {@code read} result union: text, directory or media. */
    public sealed interface Result permits TextPage, DirectoryContent, Media {
        /** The upstream JSON shape of this value (the byte payload of media is not included). */
        Map<String, Object> toMap();
    }

    /** Upstream {@code ReadToolFileSystem.read}. */
    public static Effect<Result, Object> read(Files_ files, String input, String resource, PageInput page) {
        return Eff.<Result, Object>gen(() -> readNow(files, input, resource, page));
    }

    static Result readNow(Files_ files, String input, String resource, PageInput page) {
        boolean virtual = resource.startsWith("skill://");
        ReadResult first;
        try {
            first = Eff.await(files.read(input, new Range(0, FIRST_CHUNK)));
        } catch (Eff.Failed failed) {
            if (!Tagged.isTagged(failed.error(), "Environment.WrongKind")) throw failed;
            if (!"directory".equals(actualOf(failed.error()))) {
                throw new Eff.Failed(new PathKindError(resource, "a file or directory"));
            }
            if (page.offset() != null && page.offset() < 0) throw new Eff.Failed(new DirectoryOffsetError(resource));
            return listDirectory(files, input, resource, page, "/");
        }

        String media = Mime.detectMedia(first.bytes());
        if (media != null && (MEDIA_MIMES.contains(media) || Mime.AUDIO_VIDEO.contains(media))) {
            if (sizeOf(first) > MAX_MEDIA_INGEST_BYTES) {
                throw new Eff.Failed(new MediaIngestLimitError(resource, MAX_MEDIA_INGEST_BYTES));
            }
            ReadResult whole = readFile(files, input, resource, null);
            return new Media(virtual ? resource : fileUri(input), media,
                    basename(input), whole.bytes());
        }

        boolean paged = sizeOf(first) > MAX_READ_BYTES || page.offset() != null || page.limit() != null;
        if (!paged) {
            if (containsNul(first.bytes())) throw new Eff.Failed(new BinaryFileError(resource));
            String content = decode(first.bytes());
            String[] lines = content.split("\n", -1);
            int count = lines[lines.length - 1].isEmpty() ? lines.length - 1 : lines.length;
            if (count <= MAX_READ_LINES && utf8Length(content) <= MAX_READ_BYTES) {
                return new TextPage(content, 1, count, null, null);
            }
        }
        return textPage(files, input, resource, first, page);
    }

    private static Result textPage(Files_ files, String input, String resource, ReadResult first, PageInput page) {
        Scan s = new Scan(files, input, resource, first, page);
        int requested = page.offset() == null || page.offset() == 0 ? 1 : page.offset();
        int limit = Math.min(page.limit() == null || page.limit() == 0 ? MAX_READ_LINES : page.limit(), MAX_READ_LINES);
        s.requested = requested;
        s.limit = limit;
        s.from = requested;

        List<Checkpoint> checkpoints = new ArrayList<>();
        long byteOffset = 0;
        int total = 0;
        long start = 0;
        byte[] chunk = first.bytes();
        long lastByte = 0;
        while (chunk.length > 0) {
            lastByte = byteOffset;
            if (s.firstNul == Long.MAX_VALUE) {
                int nul = indexOf(chunk, 0, 0);
                if (nul >= 0) s.firstNul = byteOffset + nul;
            }
            int count = 0;
            for (byte b : chunk) {
                if (b == 10) count++;
            }
            if (count > 0) {
                Checkpoint point = new Checkpoint(byteOffset, chunk.length, total + 1, start, total + count);
                checkpoints.add(point);
                total += count;
                if (requested > 0 && total >= requested) s.collect(point, chunk);
                start = byteOffset + lastIndexOf(chunk, 10) + 1;
            }
            byteOffset += chunk.length;
            // Any byte after a full page starts another line, even if that line has no newline for megabytes. An unfinished
            // line already too large for a page ends one that has lines, without reading the rest of it.
            if (s.next == null
                    && (s.entries.size() >= limit || s.size >= MAX_READ_BYTES
                            || (!s.entries.isEmpty() && byteOffset - start > MAX_READ_BYTES))
                    && s.consumed < byteOffset) {
                s.next = requested + s.entries.size();
            }
            if (s.next != null || byteOffset >= s.firstSize) break;
            // Grow only while skipping lines or scanning past a line too large for a page; keep page reads small.
            long length = !s.entries.isEmpty()
                    || (requested > 0 && total >= requested - 1 && byteOffset - start <= MAX_READ_BYTES)
                            ? FIRST_CHUNK
                            : Math.max(FIRST_CHUNK, Math.min(chunk.length * 4L, MAX_SCAN_CHUNK));
            byte[] more = s.range(byteOffset, Math.min(length, s.firstSize - byteOffset)).bytes();
            if (more.length == 0) break;
            chunk = more;
        }

        // EOF ends an unterminated line. A trailing newline already ended the last one.
        if (s.next == null && start < byteOffset) {
            total++;
            Checkpoint point = new Checkpoint(lastByte, chunk.length, total, start, total);
            checkpoints.add(point);
            if (requested > 0 && total >= requested) s.collect(point, chunk);
        }
        if (requested < 0 || requested > total) {
            s.tail = requested > total;
            int tailLimit = Math.min(page.limit() == null || page.limit() == 0 ? TAIL_LINES : page.limit(), TAIL_LINES);
            s.from = Math.max(1, total + 1 + (s.tail ? -tailLimit : requested));
            // Each checkpoint covers disjoint line numbers. Seek to the chunk ending the first selected line;
            // chunks in the middle of a long line have no checkpoint and are never reread.
            for (Checkpoint point : checkpoints) {
                if (point.lastLine() < s.from) continue;
                byte[] bytes = point.byteOffset() == 0 ? first.bytes()
                        : point.byteOffset() == lastByte ? chunk
                        : s.reread(point.byteOffset(), point.length());
                s.collect(point, bytes);
                if (s.next != null) break;
            }
            if (s.tail) {
                while (s.size > MAX_READ_BYTES && s.entries.size() > 1) {
                    s.size -= utf8Length(s.entries.remove(0)) + 1;
                    s.from++;
                }
                s.consumed = byteOffset;
            }
        }

        if (s.firstNul < s.consumed) throw new Eff.Failed(new BinaryFileError(resource));
        OversizedLine shown = s.entries.isEmpty() ? s.oversized : null;
        return new TextPage(String.join("\n", s.entries), shown != null ? shown.line() : s.from, s.entries.size(),
                s.next, shown);
    }

    /** Upstream {@code list}: a directory page, sorted directories first, then by name. */
    static DirectoryContent list(List<DirEntry> items, PageInput page, String sep) {
        int offset = page.offset() == null || page.offset() == 0 ? 1 : page.offset();
        int limit = Math.min(page.limit() == null || page.limit() == 0 ? MAX_READ_LINES : page.limit(), MAX_READ_LINES);
        List<Visible> visible = new ArrayList<>();
        for (DirEntry item : items) {
            if ("other".equals(item.type())) continue;
            boolean directory = "directory".equals(item.type());
            visible.add(new Visible(item.name() + (directory ? sep : ""), directory));
        }
        visible.sort((a, b) -> {
            int byKind = Boolean.compare(b.directory(), a.directory());
            return byKind != 0 ? byKind : COLLATOR.compare(a.name(), b.name());
        });
        int from = Math.min(offset - 1, visible.size());
        int to = Math.min(offset - 1 + limit, visible.size());
        List<Visible> selected = visible.subList(from, Math.max(from, to));
        List<String> names = new ArrayList<>();
        for (Visible entry : selected) names.add(entry.name());
        Integer next = offset - 1 + selected.size() < visible.size() ? offset + selected.size() : null;
        return new DirectoryContent(names, next);
    }

    private static Result listDirectory(Files_ files, String input, String resource, PageInput page, String sep) {
        List<DirEntry> entries;
        try {
            entries = Eff.await(files.list(input));
        } catch (Eff.Failed failed) {
            if (Tagged.isTagged(failed.error(), "Environment.WrongKind")) {
                throw new Eff.Failed(new PathKindError(resource, "a file or directory"));
            }
            throw failed;
        }
        return list(entries, page, sep);
    }

    /** Upstream {@code readFile}: a read whose WrongKind becomes "a file". */
    static ReadResult readFile(Files_ files, String input, String resource, Range range) {
        try {
            return Eff.await(files.read(input, range));
        } catch (Eff.Failed failed) {
            if (Tagged.isTagged(failed.error(), "Environment.WrongKind")) {
                throw new Eff.Failed(new PathKindError(resource, "a file"));
            }
            throw failed;
        }
    }

    /** A line-selection checkpoint: a chunk's byte offset and length and the line numbers it covers. */
    private record Checkpoint(long byteOffset, long length, int firstLine, long start, int lastLine) {}

    private record Visible(String name, boolean directory) {}

    /** Mutable state of one scan in {@link #textPage}. */
    private static final class Scan {
        final Files_ files;
        final String input;
        final String resource;
        final ReadResult first;
        final long firstSize;
        final List<String> entries = new ArrayList<>();
        int requested;
        int limit;
        int from;
        boolean tail;
        long size;
        long consumed;
        Integer next;
        long firstNul = Long.MAX_VALUE;
        OversizedLine oversized;

        Scan(Files_ files, String input, String resource, ReadResult first, PageInput page) {
            this.files = files;
            this.input = input;
            this.resource = resource;
            this.first = first;
            this.firstSize = sizeOf(first);
        }

        ReadResult range(long offset, long length) {
            return readFile(files, input, resource, new Range(offset, length));
        }

        byte[] reread(long offset, long length) {
            byte[] bytes = range(offset, length).bytes();
            if (bytes.length == length) return bytes;
            byte[] result = new byte[(int) length];
            System.arraycopy(bytes, 0, result, 0, bytes.length);
            int filled = bytes.length;
            while (filled < length) {
                byte[] more = range(offset + filled, length - filled).bytes();
                if (more.length == 0) break;
                System.arraycopy(more, 0, result, filled, more.length);
                filled += more.length;
            }
            return Arrays.copyOf(result, filled);
        }

        /** Selects complete lines in this chunk. Only a line that began in an earlier chunk needs a separate read. */
        void collect(Checkpoint point, byte[] chunk) {
            long st = point.start();
            int local = (int) Math.max(0, st - point.byteOffset());
            for (int line = point.firstLine(); line < from && local < chunk.length; local++) {
                if (chunk[local] != 10) continue;
                line++;
                st = point.byteOffset() + local + 1;
            }
            for (int line = Math.max(point.firstLine(), from); line <= point.lastLine(); line++) {
                if (!tail && (entries.size() >= limit || size >= MAX_READ_BYTES)) {
                    next = line;
                    return;
                }
                int lf = indexOf(chunk, 10, local);
                long end = point.byteOffset() + (lf < 0 ? chunk.length : lf);
                long bytes = end - st;
                boolean tooLarge = bytes > MAX_READ_BYTES;
                if (tooLarge && !tail && !entries.isEmpty()) {
                    next = line;
                    return;
                }
                long length = tooLarge ? EXCERPT_BYTES : bytes;
                byte[] data;
                if (st >= point.byteOffset()) {
                    data = sub(chunk, st - point.byteOffset(), st - point.byteOffset() + length);
                } else if (st + length <= first.bytes().length) {
                    data = sub(first.bytes(), st, st + length);
                } else {
                    data = reread(st, length);
                }
                String text = decode(data);
                // Single-chunk pages decode from byte zero. Streamed pages decode from the selected line,
                // except a past-end tail, whose embedded BOM remains content.
                if (text.startsWith("﻿")
                        && (st == 0 || (!tail && line == from && first.bytes().length < firstSize))) {
                    text = text.substring(1);
                }
                if (tooLarge) {
                    oversized = new OversizedLine(line, (int) bytes, TextBoundary.head(text, EXCERPT_CHARS));
                    consumed = end + (lf >= 0 ? 1 : 0);
                    if (!tail) {
                        if (consumed < firstSize) next = line + 1;
                        return;
                    }
                    // A tail keeps only the lines after it.
                    entries.clear();
                    size = 0;
                    from = line + 1;
                } else {
                    if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
                    long cost = utf8Length(text) + (entries.isEmpty() ? 0 : 1);
                    if (!tail && !entries.isEmpty() && size + cost > MAX_READ_BYTES) {
                        next = line;
                        return;
                    }
                    entries.add(text);
                    size += cost;
                    consumed = end + (lf >= 0 ? 1 : 0);
                }
                local = lf + 1;
                st = end + 1;
            }
        }
    }

    // ---- byte and string helpers (JavaScript semantics) ---------------------------------------------------------

    static long sizeOf(ReadResult result) {
        return ((Number) result.info().size()).longValue();
    }

    private static String actualOf(Object error) {
        return String.valueOf(((TaggedErr) error).get("actual"));
    }

    private static String decode(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static long utf8Length(String text) {
        return Bom.encodeUtf8(text).length;
    }

    private static boolean containsNul(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) return true;
        }
        return false;
    }

    private static int indexOf(byte[] bytes, int value, int from) {
        for (int i = Math.max(0, from); i < bytes.length; i++) {
            if (bytes[i] == value) return i;
        }
        return -1;
    }

    private static int lastIndexOf(byte[] bytes, int value) {
        for (int i = bytes.length - 1; i >= 0; i--) {
            if (bytes[i] == value) return i;
        }
        return -1;
    }

    /** JavaScript {@code subarray}: both ends clamped to the array. */
    private static byte[] sub(byte[] bytes, long from, long to) {
        int a = (int) Math.min(Math.max(0, from), bytes.length);
        int b = (int) Math.min(Math.max(0, to), bytes.length);
        return Arrays.copyOfRange(bytes, a, Math.max(a, b));
    }

    /** Node {@code path.basename} on POSIX paths. */
    static String basename(String path) {
        String trimmed = path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed.substring(trimmed.lastIndexOf('/') + 1);
    }

    /** Upstream {@code pathToFileURL(input).href}. */
    static String fileUri(String input) {
        Path path = Paths.get(input);
        return path.toUri().toString();
    }

    /** Base64 of the media bytes, for the model-facing data URI. */
    public static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
