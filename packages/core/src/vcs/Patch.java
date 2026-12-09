package opencode.core.vcs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Upstream {@code export * as VcsPatch from "./patch.js"}. jsdiff's {@code formatPatch(structuredPatch(...))} is
 * reimplemented here for the only shapes upstream uses (one side empty, context 0).
 */
public final class Patch {
    private Patch() {}

    /** Effectively "full file" context; adapters use it when no context is requested. */
    public static final long PATCH_CONTEXT_LINES = 2_147_483_647L;
    public static final long MAX_PATCH_BYTES = 10_000_000L;
    public static final long MAX_TOTAL_PATCH_BYTES = 10_000_000L;

    /** Upstream {@code interface Patch}. */
    public record PatchText(String text, boolean truncated) {}

    public record Counts(int additions, int deletions) {}

    private static final String SEPARATOR = "=".repeat(67);

    private static List<String> lines(String s) {
        List<String> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        int i = 0;
        while (i < s.length()) {
            int nl = s.indexOf('\n', i);
            if (nl < 0) {
                out.add(s.substring(i));
                break;
            }
            out.add(s.substring(i, nl));
            i = nl + 1;
        }
        return out;
    }

    private static String format(String file, String oldStr, String newStr) {
        List<String> ret = new ArrayList<>();
        ret.add("Index: " + file);
        ret.add(SEPARATOR);
        ret.add("--- " + file + "\t");
        ret.add("+++ " + file + "\t");
        List<String> oldLines = lines(oldStr);
        List<String> newLines = lines(newStr);
        if (!oldLines.isEmpty() || !newLines.isEmpty()) {
            int oldStart = oldLines.isEmpty() ? 0 : 1;
            int newStart = newLines.isEmpty() ? 0 : 1;
            ret.add("@@ -" + oldStart + "," + oldLines.size() + " +" + newStart + "," + newLines.size() + " @@");
            for (String l : oldLines) ret.add("-" + l);
            if (!oldLines.isEmpty() && !oldStr.endsWith("\n")) ret.add("\\ No newline at end of file");
            for (String l : newLines) ret.add("+" + l);
            if (!newLines.isEmpty() && !newStr.endsWith("\n")) ret.add("\\ No newline at end of file");
        }
        return String.join("\n", ret) + "\n";
    }

    public static String emptyPatch(String file) {
        return format(file, "", "");
    }

    public static String addPatch(String file, String content) {
        return format(file, "", content);
    }

    public static String deletePatch(String file, String content) {
        return format(file, content, "");
    }

    /** Count changed lines in a unified diff, ignoring {@code +++}/{@code ---} file headers. */
    public static Counts countPatch(String patch) {
        int additions = 0;
        int deletions = 0;
        for (String line : patch.split("\n", -1)) {
            if (line.startsWith("+") && !line.startsWith("+++")) additions++;
            else if (line.startsWith("-") && !line.startsWith("---")) deletions++;
        }
        return new Counts(additions, deletions);
    }

    private record Quoted(String value, int end) {}

    private static Quoted parseQuotedPath(String value) {
        StringBuilder out = new StringBuilder();
        for (int idx = 1; idx < value.length(); idx++) {
            char ch = value.charAt(idx);
            if (ch == '"') return new Quoted(out.toString(), idx + 1);
            if (ch != '\\') {
                out.append(ch);
                continue;
            }
            idx++;
            if (idx >= value.length()) continue;
            char next = value.charAt(idx);
            switch (next) {
                case 't' -> out.append('\t');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                default -> out.append(next);
            }
        }
        return null;
    }

    private static String parsePathToken(String value) {
        if (!value.startsWith("\"")) return value.split("\t", -1)[0];
        Quoted q = parseQuotedPath(value);
        return q == null ? value : q.value();
    }

    private static String fileFromDiffPath(String value) {
        if (value == null || value.isEmpty() || value.equals("/dev/null")) return null;
        String file = parsePathToken(value);
        if (file.startsWith("a/") || file.startsWith("b/")) return file.substring(2);
        return file;
    }

    private static String fileFromGitHeader(String header) {
        if (header.startsWith("\"")) {
            Quoted first = parseQuotedPath(header);
            String second = first == null ? null : header.substring(first.end()).stripLeading();
            if (second == null || second.isEmpty()) return null;
            if (!second.startsWith("\"")) return fileFromDiffPath(second);
            Quoted q = parseQuotedPath(second);
            return fileFromDiffPath(q == null ? null : q.value());
        }
        int separator = header.indexOf(" b/");
        if (separator == -1) return null;
        return fileFromDiffPath(header.substring(separator + 1));
    }

    private static String firstGroup(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static final Pattern PLUS = Pattern.compile("^\\+\\+\\+ (.+)$", Pattern.MULTILINE);
    private static final Pattern MINUS = Pattern.compile("^--- (.+)$", Pattern.MULTILINE);
    private static final Pattern GIT = Pattern.compile("^diff --git (.+)$", Pattern.MULTILINE);
    private static final Pattern START = Pattern.compile("(?:^|\\n)diff --git ");

    private static String fileFromPatchChunk(String chunk) {
        String next = firstGroup(PLUS, chunk);
        String before = firstGroup(MINUS, chunk);
        String file = fileFromDiffPath(next);
        if (file == null) file = fileFromDiffPath(before);
        if (file != null) return file;
        String header = firstGroup(GIT, chunk);
        return fileFromGitHeader(header == null ? "" : header);
    }

    /** Split {@code git diff}-format output into per-file chunks, dropping a trailing partial chunk when truncated. */
    public static List<String> splitGitPatch(PatchText patch) {
        List<Integer> starts = new ArrayList<>();
        Matcher m = START.matcher(patch.text());
        while (m.find()) starts.add(m.group().startsWith("\n") ? m.start() + 1 : m.start());
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            int end = i + 1 < starts.size() ? starts.get(i + 1) : patch.text().length();
            chunks.add(patch.text().substring(starts.get(i), end));
        }
        if (!patch.truncated()) return chunks;
        return chunks.isEmpty() ? chunks : new ArrayList<>(chunks.subList(0, chunks.size() - 1));
    }

    /** Map per-file chunks by the file they touch, concatenating chunks for the same file. */
    public static Map<String, String> chunksByFile(PatchText patch, IntFunction<Optional<String>> fallback) {
        Map<String, String> acc = new LinkedHashMap<>();
        List<String> chunks = splitGitPatch(patch);
        for (int index = 0; index < chunks.size(); index++) {
            String chunk = chunks.get(index);
            String file = fileFromPatchChunk(chunk);
            if (file == null) file = fallback.apply(index).orElse(null);
            if (file == null) continue;
            acc.merge(file, chunk, String::concat);
        }
        return acc;
    }
}
