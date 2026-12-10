package opencode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolFailure;

/** Reduced port of read-filesystem.ts: line-paged file reads and directory listings. */
public final class ReadFilesystem {
    public static final int MAX_READ_LINES = 2_000;
    public static final int MAX_READ_BYTES = 50 * 1024;
    public static final int EXCERPT_CHARS = 2_000;
    static final int TAIL_LINES = 100;
    private static final int EXCERPT_BYTES = 4 * (EXCERPT_CHARS + 1);
    private static final ObjectMapper JSON = new ObjectMapper();

    private ReadFilesystem() {}

    public static Tool tool(Path root) {
        return ToolSupport.of(
                "read",
                "Read a file or directory. Files are returned as numbered lines (\"N: text\"), at most "
                        + MAX_READ_LINES + " lines or " + (MAX_READ_BYTES / 1024) + " KiB per call; when truncated the "
                        + "output ends with a \"next offset\" to continue from. offset is 1-based; a negative offset "
                        + "counts from the end of the file. Directories list their entries (subdirectories end with /).",
                schema(),
                (input, ctx) -> run(root, input));
    }

    private static ObjectNode schema() {
        ObjectNode s = JSON.createObjectNode();
        s.put("type", "object");
        ObjectNode p = s.putObject("properties");
        p.putObject("path").put("type", "string").put("description", "File or directory path (relative to the workspace root or absolute)");
        p.putObject("offset").put("type", "integer").put("description", "1-based line (or entry) to start from; negative counts from the end");
        p.putObject("limit").put("type", "integer").put("minimum", 0).put("description", "Maximum lines (or entries) to return");
        s.putArray("required").add("path");
        return s;
    }

    private static Effect<String, ToolFailure> run(Path root, JsonNode input) {
        return Effect.suspend(() -> {
            try {
                return Effect.succeed(read(root, input));
            } catch (Fail f) {
                return Effect.fail(new ToolFailure(f.getMessage()));
            } catch (IOException | RuntimeException e) {
                return Effect.fail(new ToolFailure("Failed to read: " + e.getMessage()));
            }
        });
    }

    private static final class Fail extends RuntimeException {
        Fail(String m) {
            super(m, null, false, false);
        }
    }

    private static String read(Path root, JsonNode input) throws IOException {
        JsonNode pn = input.get("path");
        if (pn == null || !pn.isTextual() || pn.asText().isEmpty()) throw new Fail("path is required");
        String resource = pn.asText();
        JsonNode on = input.get("offset");
        JsonNode ln = input.get("limit");
        if (on != null && !on.isNull() && !on.isIntegralNumber()) throw new Fail("offset must be an integer");
        if (ln != null && !ln.isNull() && (!ln.isIntegralNumber() || ln.asLong() < 0))
            throw new Fail("limit must be a non-negative integer");
        long offset = on == null || on.isNull() ? 0 : on.asLong();
        long limitIn = ln == null || ln.isNull() ? 0 : ln.asLong();

        Path p = root.resolve(resource).normalize();
        if (!Files.exists(p)) throw new Fail("File not found: " + resource);
        if (Files.isDirectory(p)) {
            if (offset < 0)
                throw new Fail("A negative offset only works for files, and " + resource + " is a directory");
            return list(p, offset, limitIn);
        }
        if (!Files.isRegularFile(p)) throw new Fail("Path is not a file or directory: " + resource);
        return text(Files.readAllBytes(p), resource, offset, limitIn);
    }

    private static String list(Path dir, long offsetIn, long limitIn) throws IOException {
        List<String[]> items = new ArrayList<>(); // {sortName, display, isDir}
        try (Stream<Path> s = Files.list(dir)) {
            for (Path e : (Iterable<Path>) s::iterator) {
                String n = e.getFileName().toString();
                if (Files.isDirectory(e)) items.add(new String[] {n, n + "/", "1"});
                else if (Files.isRegularFile(e)) items.add(new String[] {n, n, "0"});
            }
        }
        items.sort(Comparator.<String[], Integer>comparing(a -> a[2].equals("1") ? 0 : 1)
                .thenComparing(a -> a[0], String.CASE_INSENSITIVE_ORDER)
                .thenComparing(a -> a[0]));
        int offset = (int) Math.max(1, Math.min(offsetIn == 0 ? 1 : offsetIn, Integer.MAX_VALUE - 1));
        int limit = (int) Math.min(limitIn == 0 ? MAX_READ_LINES : limitIn, MAX_READ_LINES);
        int from = Math.min(offset - 1, items.size());
        int to = (int) Math.min((long) from + limit, items.size());
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) sb.append(items.get(i)[1]).append('\n');
        if (to < items.size()) sb.append("\n(next offset: ").append(to + 1).append(")");
        else sb.append("\n(End of directory - ").append(items.size()).append(" entries total)");
        return sb.toString();
    }

    private static String text(byte[] b, String resource, long offsetIn, long limitIn) {
        // Line k (1-based) spans [starts[k-1], ends[k-1]) excluding the LF.
        List<int[]> lines = new ArrayList<>();
        int start = 0;
        int firstNul = -1;
        for (int i = 0; i < b.length; i++) {
            if (b[i] == 0 && firstNul < 0) firstNul = i;
            if (b[i] == '\n') {
                lines.add(new int[] {start, i});
                start = i + 1;
            }
        }
        if (start < b.length) lines.add(new int[] {start, b.length});
        int total = lines.size();

        long requested = offsetIn == 0 ? 1 : offsetIn;
        int limit = (int) Math.min(limitIn == 0 ? MAX_READ_LINES : limitIn, MAX_READ_LINES);
        boolean tail = requested > total && total > 0;
        long fromL;
        if (tail) {
            fromL = Math.max(1, total + 1 - Math.min(limitIn == 0 ? TAIL_LINES : limitIn, TAIL_LINES));
            limit = Integer.MAX_VALUE;
        } else if (requested < 0) {
            fromL = Math.max(1, total + 1 + requested);
        } else {
            fromL = requested;
        }
        if (total == 0 || (!tail && fromL > total)) {
            if (firstNul >= 0) throw new Fail("Cannot read binary file: " + resource);
            return total == 0 ? "(empty file)" : "(offset " + fromL + " is past the end of the file; " + total + " lines total)";
        }
        int from = (int) fromL;

        List<String> entries = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        long size = 0;
        Integer next = null;
        String oversized = null;
        int oversizedLine = 0;
        int oversizedBytes = 0;
        int consumed = 0;
        for (int line = from; line <= total; line++) {
            int[] r = lines.get(line - 1);
            int bytes = r[1] - r[0];
            boolean tooLarge = bytes > MAX_READ_BYTES;
            if (!tail && (entries.size() >= limit || size >= MAX_READ_BYTES)) {
                next = line;
                break;
            }
            if (tooLarge) {
                if (!tail && !entries.isEmpty()) {
                    next = line;
                    break;
                }
                int n = Math.min(bytes, EXCERPT_BYTES);
                String t = new String(b, r[0], n, StandardCharsets.UTF_8);
                if (r[0] == 0 && t.startsWith("﻿")) t = t.substring(1);
                oversized = head(t, EXCERPT_CHARS);
                oversizedLine = line;
                oversizedBytes = bytes;
                consumed = Math.min(b.length, r[1] + 1);
                if (!tail) {
                    if (line < total) next = line + 1;
                    break;
                }
                entries.clear();
                numbers.clear();
                size = 0;
                continue;
            }
            String t = new String(b, r[0], bytes, StandardCharsets.UTF_8);
            if (r[0] == 0 && t.startsWith("﻿")) t = t.substring(1);
            if (t.endsWith("\r")) t = t.substring(0, t.length() - 1);
            long cost = t.getBytes(StandardCharsets.UTF_8).length + (entries.isEmpty() ? 0 : 1);
            if (!tail && !entries.isEmpty() && size + cost > MAX_READ_BYTES) {
                next = line;
                break;
            }
            entries.add(t);
            numbers.add(line);
            size += cost;
            consumed = Math.min(b.length, r[1] + 1);
            oversized = null;
        }
        if (tail) {
            while (size > MAX_READ_BYTES && entries.size() > 1) {
                size -= entries.remove(0).getBytes(StandardCharsets.UTF_8).length + 1;
                numbers.remove(0);
            }
            consumed = b.length;
        }
        if (firstNul >= 0 && firstNul < consumed) throw new Fail("Cannot read binary file: " + resource);

        StringBuilder sb = new StringBuilder();
        if (entries.isEmpty() && oversized != null) {
            sb.append(oversizedLine).append(": ").append(oversized).append('\n');
            sb.append("(line ").append(oversizedLine).append(" is ").append(oversizedBytes)
                    .append(" bytes; showing only its first ").append(EXCERPT_CHARS).append(" characters)\n");
        } else {
            for (int i = 0; i < entries.size(); i++)
                sb.append(numbers.get(i)).append(": ").append(entries.get(i)).append('\n');
        }
        if (next != null) sb.append("\n(next offset: ").append(next).append(")");
        else sb.append("\n(End of file - ").append(total).append(" lines total)");
        return sb.toString();
    }

    private static String head(String s, int chars) {
        if (s.length() <= chars) return s;
        int end = chars;
        if (Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }
}
