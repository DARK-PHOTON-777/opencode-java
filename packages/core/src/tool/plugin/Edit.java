package opencode.core.tool.plugin;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.schema.TaggedErr;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.Tool;
import opencode.core.Flag;
import opencode.core.FileAccess;
import opencode.core.FileMutation;
import opencode.core.FileWrite;
import opencode.core.Permission;
import opencode.core.environment.Files;
import opencode.core.plugin.Context;
import opencode.core.tool.Runtime;
import opencode.schema.FileDiff.Info;
import opencode.util.Bom;

/**
 * Port of core/src/tool/plugin/edit.ts (namespace {@code EditTool}). Model-facing exact-edit leaf. Relative paths
 * resolve within the active Location. Absolute paths inside that Location are accepted, while explicit absolute
 * external paths retain mutation capability through a separate external_directory approval before edit approval.
 *
 * <p>Matching works on the LF view that Read shows the model and maps offsets back to the source, so CRLF and mixed
 * line endings neither block matches nor leak into untouched regions. Upstream's JS string offsets are UTF-16 code
 * units, the same as Java's {@code String} indices, so the offsets carry over unchanged.
 */
public final class Edit {
    private Edit() {}

    public static final String NAME = "edit";

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION = "Edit the contents of a file by finding and replacing exact text. When editing "
            + "text from Read output, preserve the exact indentation (tabs or spaces) and omit the line-number prefix, "
            + "such as `1: `. Never include the prefix in oldString or newString. Write line breaks as \\n; the file's "
            + "existing CRLF or LF line endings are matched and preserved. To change line endings themselves, make "
            + "oldString and newString differ only in \\r; that edit applies to the exact bytes. If there is no exact "
            + "match, the edit retries while ignoring typographic quote, dash, and space variants, then trailing "
            + "whitespace on each line. The edit fails if oldString is not found. By default, oldString must identify a "
            + "UNIQUE location. Multiple matches FAIL unless replaceAll is true. Add more surrounding context to "
            + "disambiguate, or set replaceAll to true to replace every occurrence. Use replaceAll when the change should "
            + "apply to every occurrence, such as renaming a variable.";

    /** The Code Mode description, verbatim from upstream. */
    public static final String CODEMODE_DESCRIPTION = "Edit a file by replacing `oldString` with `newString` (must differ). "
            + "Preserve exact indentation without line-number prefixes. Use `\\n` for line breaks; existing LF/CRLF endings "
            + "are preserved unless `oldString` and `newString` differ only in `\\r`. `oldString` must match once unless "
            + "`replaceAll` is true; add context to disambiguate.";

    /** Upstream {@code Input} as a JSON Schema (the Java port has no Effect-to-JSON-Schema generator). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "path", Map.of("type", "string", "description", "File to edit"),
                    "oldString", Map.of("type", "string", "description", "Exact text to find and replace"),
                    "newString", Map.of("type", "string", "description",
                            "Text to replace oldString with (must differ from oldString)"),
                    "replaceAll", Map.of("type", "boolean", "description",
                            "Whether to replace every occurrence of oldString. When false, oldString must match exactly "
                                    + "once. Defaults to false.")),
            "required", List.of("path", "oldString", "newString"),
            "additionalProperties", false);

    /** Upstream {@code Output = Schema.String}. */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of("type", "string");

    private static final String CRLF = "\r\n";
    private static final int HINT_LINES = 12;
    private static final int HINT_LINE_LENGTH = 200;

    /** Upstream {@code Input.Type}; {@code replaceAll} is null when the key is absent. */
    public record Input(String path, String oldString, String newString, Boolean replaceAll) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Input((String) map.get("path"), (String) map.get("oldString"), (String) map.get("newString"),
                    (Boolean) map.get("replaceAll"));
        }
    }

    /** Upstream {@code { output, metadata: { files: [diff] } }}. */
    public record Result(String output, Map<String, Object> metadata) {}

    private record Match(int start, int end) {}

    private record View(List<Match> matches, Function<Match, String> replace) {}

    /** Upstream {@code Effect.fail(new ToolFailure({ message }))}. */
    private static Eff.Failed failed(String message) {
        return new Eff.Failed(new Runtime.Failure(message, null));
    }

    /**
     * Upstream {@code execute}: the whole edit runs under the path's transaction lock; non-ToolFailure errors are wrapped
     * as {@code Unable to edit}.
     */
    public static Effect<Result, Object> execute(FileMutation.Service fileMutation, FileWrite.Service fileWrite,
            Permission.Service permission, Input input, FileAccess.Invocation context) {
        Effect<Result, Object> body = Eff.gen(() -> run(fileMutation, fileWrite, permission, input, context));
        return fileMutation.withLock(List.<Object>of(input.path())).apply(body)
                .mapError(Runtime.toolFailure("Unable to edit " + input.path()));
    }

    private static Result run(FileMutation.Service fileMutation, FileWrite.Service fileWrite,
            Permission.Service permission, Input input, FileAccess.Invocation context) throws Throwable {
        String path = input.path();
        if (input.oldString().equals(input.newString())) {
            throw failed("No changes to apply: oldString and newString are identical.");
        }
        if (input.oldString().isEmpty()) {
            throw failed("oldString must not be empty. Use write to create or overwrite a file.");
        }

        FileAccess.Target target = Eff.await(fileWrite.target(path, context));
        Files.Files_ files = target.environment().files();

        Bom.Split original;
        try {
            original = Eff.await(FileMutation.readEditableText(files, target.absolute()));
        } catch (Eff.Failed failed) {
            Object error = failed.error();
            if (Tagged.isTagged(error, "Environment.NotFound")) throw failed("File not found: " + path);
            if (error instanceof FileMutation.InvalidUtf8Error invalid) {
                throw failed("Unable to edit " + path + ": " + invalid.message());
            }
            if (Tagged.isTagged(error, "Environment.WrongKind")) {
                if ("directory".equals(((TaggedErr) error).get("actual"))) {
                    throw failed("Path is a directory, not a file: " + path);
                }
                throw new Eff.Failed(new Runtime.Failure("Unable to edit " + path, error));
            }
            throw failed;
        }
        String source = original.text();
        // Strings that differ only in \r ask to change line endings themselves, so they apply to the exact bytes.
        // Every other edit matches the LF view Read shows the model and keeps the file's endings.
        boolean endingsOnly = input.oldString().replace("\r", "").equals(input.newString().replace("\r", ""));
        List<Match> matches;
        Function<Match, String> replace;
        if (endingsOnly) {
            matches = findOccurrences(source, input.oldString());
            replace = match -> input.newString();
        } else {
            View view = matchView(source, input.oldString(), input.newString());
            matches = view.matches();
            replace = view.replace();
        }
        int replacements = matches.size();
        boolean replaceAll = Boolean.TRUE.equals(input.replaceAll());
        List<Match> selected = replaceAll ? matches : matches.subList(0, Math.min(1, matches.size()));
        StringBuilder rebuilt = new StringBuilder();
        int prev = 0;
        for (Match match : selected) {
            rebuilt.append(source, prev, match.start());
            rebuilt.append(replace.apply(match));
            prev = match.end();
        }
        rebuilt.append(source.substring(prev));
        String replaced = rebuilt.toString();
        Info preview = replacements > 0 && (replacements == 1 || replaceAll)
                ? FileDiff.fileDiff(target.resource(), source, replaced)
                : null;
        Eff.await(fileWrite.authorize(target, context, preview));
        if (replacements == 0) {
            // The hint shows file contents, so only when reading this file is already allowed.
            boolean readable = Eff.await(permission.allows(Permission.request(context, "read",
                    List.of(target.resource()), List.of("*"), null)));
            String hint = readable ? missHint(source, input.oldString(), input.newString()) : null;
            throw failed("Could not find oldString in " + path + ". It must match exactly, including whitespace and "
                    + "indentation." + (hint != null ? "\n\n" + hint : ""));
        }
        if (replacements > 1 && !replaceAll) {
            throw failed("Found " + replacements + " matches for oldString, but expected exactly one. Add more "
                    + "surrounding context to make oldString unique, or set replaceAll to true to replace every occurrence.");
        }
        if (replaced.equals(source)) {
            throw failed(endingsOnly
                    ? "No changes to apply: " + path + " already has those line endings."
                    : "No changes to apply: the edit leaves " + path + " unchanged. Line endings follow the file; to "
                            + "change them, write \\r explicitly in oldString or newString.");
        }
        FileWrite.Written result = Eff.await(fileWrite.commit(target, replaced));
        String formatted = result.formatted() != null
                ? result.formatted()
                : Eff.await(FileMutation.readText(files, target.absolute())).text();
        Info diff = preview != null && result.resource().equals(target.resource()) && formatted.equals(replaced)
                ? preview
                : FileDiff.fileDiff(result.resource(), source, formatted);
        return new Result("Edited " + result.resource() + " (" + replacements + " replacement"
                + (replacements == 1 ? "" : "s") + ")", Map.of("files", List.of(diff)));
    }

    /** The tool as the opencode.ai runtime runs it; {@code invocation} maps a call to its session and call ids. */
    public static Tool tool(FileMutation.Service fileMutation, FileWrite.Service fileWrite, Permission.Service permission,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, DESCRIPTION, INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(fileMutation, fileWrite, permission, Input.from(input),
                        invocation.apply(context))
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the edit tool with the host, with the edit permission and a Code Mode entry
     * when Code Mode is on.
     */
    public static Effect<Void, Object> plugin(Context ctx, FileMutation.Service fileMutation, FileWrite.Service fileWrite,
            Permission.Service permission, Flag.Service flags,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return ctx.tool().transform(editor -> editor.add(
                tool(fileMutation, fileWrite, permission, invocation),
                flags.current().full_codemode().enabled()
                        ? new Context.Options(new Context.Codemode(true, CODEMODE_DESCRIPTION), "edit")
                        : new Context.Options(Boolean.FALSE, "edit")))
                .orDie();
    }

    // ------------------------------------------------------------------ matching

    private static String jsTrimEnd(String value) {
        int end = value.length();
        while (end > 0 && isJsSpace(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }

    private static String jsTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isJsSpace(value.charAt(start))) start++;
        while (end > start && isJsSpace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    /** JavaScript's WhiteSpace and LineTerminator code points. */
    private static boolean isJsSpace(char c) {
        return switch (c) {
            case '\t', '\n', '\u000B', '\f', '\r', ' ', ' ', ' ', ' ', ' ', ' ', ' ',
                    '　', '﻿' -> true;
            default -> c >= ' ' && c <= ' ';
        };
    }

    /** JavaScript's {@code \s} as a regex class. */
    private static final String JS_WS = "[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]";

    /** {@code str.split(sep)} with JavaScript's keep-trailing-empties behaviour. */
    private static List<String> splitKeep(String value, String separator) {
        return new ArrayList<>(Arrays.asList(value.split(Pattern.quote(separator), -1)));
    }

    private static int count(String value, String part) {
        return (value.length() - value.replace(part, "").length()) / part.length();
    }

    private static String normalizeForMatch(String value) {
        return value
                .replaceAll("[\\u2018\\u2019\\u201A\\u201B]", "'")
                .replaceAll("[\\u201C\\u201D\\u201E\\u201F]", "\"")
                .replaceAll("[\\u2010\\u2011\\u2012\\u2013\\u2014\\u2015\\u2212]", "-")
                .replaceAll("[\\u00A0\\u2002-\\u200A\\u202F\\u205F\\u3000]", " ");
    }

    private static List<Match> findOccurrences(String content, String search) {
        List<Match> result = new ArrayList<>();
        int offset = 0;
        while ((offset = content.indexOf(search, offset)) != -1) {
            result.add(new Match(offset, offset + search.length()));
            offset += search.length();
        }
        return result;
    }

    private static final Pattern LINE = Pattern.compile("[^\\n]*(?:\\n|\\z)");

    private record Line(int start, int end, String text, int contentEnd, boolean newline) {}

    private static List<Match> findLineOccurrences(String content, String search) {
        boolean trailingNewline = search.endsWith("\n");
        List<String> expected = splitKeep(search, "\n");
        if (trailingNewline) expected.remove(expected.size() - 1);
        List<Line> lines = new ArrayList<>();
        Matcher matcher = LINE.matcher(content);
        while (matcher.find()) {
            String raw = matcher.group();
            if (raw.isEmpty()) continue;
            boolean newline = raw.endsWith("\n");
            String text = newline ? raw.substring(0, raw.length() - 1) : raw;
            int start = matcher.start();
            lines.add(new Line(start, start + raw.length(), text,
                    start + text.length() - (text.endsWith("\r") ? 1 : 0), newline));
        }
        List<Match> candidates = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            int to = Math.min(index + expected.size(), lines.size());
            List<Line> actual = lines.subList(index, to);
            if (actual.size() != expected.size()) continue;
            boolean same = true;
            for (int i = 0; i < actual.size() && same; i++) {
                same = normalizeForMatch(jsTrimEnd(actual.get(i).text()))
                        .equals(normalizeForMatch(jsTrimEnd(expected.get(i))));
            }
            if (!same) continue;
            Line last = actual.get(actual.size() - 1);
            if (trailingNewline && !last.newline()) continue;
            Line line = lines.get(index);
            candidates.add(new Match(line.start(), trailingNewline ? last.end() : last.contentEnd()));
        }
        List<Match> result = new ArrayList<>();
        for (Match candidate : candidates) {
            boolean overlaps = false;
            for (Match match : result) {
                if (match.end() > candidate.start() && match.start() < candidate.end()) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) result.add(candidate);
        }
        return result;
    }

    private static boolean hasBareLf(String text) {
        for (int index = text.indexOf('\n'); index != -1; index = text.indexOf('\n', index + 1)) {
            if (index == 0 || text.charAt(index - 1) != '\r') return true;
        }
        return false;
    }

    /** The dominant line ending in text, or fallback when there is none. */
    private static String lineEnding(String text, String fallback) {
        if (!text.contains(CRLF)) return text.contains("\n") ? "\n" : fallback;
        int crlfCount = count(text, CRLF);
        int lfCount = count(text, "\n") - crlfCount;
        if (crlfCount == lfCount) return fallback;
        return crlfCount > lfCount ? CRLF : "\n";
    }

    /**
     * Joins the replacement's lines with line endings taken from the matched source region. A replacement line that
     * keeps a region line (longest common subsequence, compared like the trailing-whitespace tier) reuses that line's
     * ending; a line that changes in place reuses the ending of the line it replaces; only lines beyond those take
     * {@code fallback}. Unchanged context inside a match therefore keeps its bytes even in a mixed-ending file.
     */
    private static String withRegionEndings(String region, String replacement, String fallback) {
        if (!replacement.contains("\n")) return replacement;
        if (!region.contains("\n")) return fallback.equals("\n") ? replacement : replacement.replace("\n", fallback);
        if (fallback.equals("\n") && !region.contains(CRLF)) return replacement;
        if (fallback.equals(CRLF) && !hasBareLf(region)) return replacement.replace("\n", CRLF);
        List<String> before = Arrays.asList(Pattern.compile("\\r?\\n").split(region, -1));
        List<String> endings = new ArrayList<>();
        Matcher ending = Pattern.compile("\\r?\\n").matcher(region);
        while (ending.find()) endings.add(ending.group());
        List<String> after = splitKeep(replacement, "\n");
        List<String> beforeKeys = before.stream().map(line -> normalizeForMatch(jsTrimEnd(line))).toList();
        List<String> afterKeys = after.stream().map(line -> normalizeForMatch(jsTrimEnd(line))).toList();
        Integer[] source = alignLines(beforeKeys, afterKeys);
        StringBuilder out = new StringBuilder();
        for (int index = 0; index < after.size(); index++) {
            out.append(after.get(index));
            if (index == after.size() - 1) continue;
            Integer kept = source[index];
            out.append(kept != null && kept < endings.size() ? endings.get(kept) : fallback);
        }
        return out.toString();
    }

    /**
     * For each line of {@code after}, the index of the {@code before} line it keeps (longest common subsequence) or,
     * between kept lines, the line it takes the place of; null for lines with no counterpart.
     */
    private static Integer[] alignLines(List<String> before, List<String> after) {
        int width = after.size() + 1;
        int[] table = new int[(before.size() + 1) * width];
        for (int i = before.size() - 1; i >= 0; i--) {
            for (int j = after.size() - 1; j >= 0; j--) {
                table[i * width + j] = before.get(i).equals(after.get(j))
                        ? table[(i + 1) * width + j + 1] + 1
                        : Math.max(table[(i + 1) * width + j], table[i * width + j + 1]);
            }
        }
        Integer[] result = new Integer[after.size()];
        List<Integer> gapBefore = new ArrayList<>();
        List<Integer> gapAfter = new ArrayList<>();
        Runnable flush = () -> {
            for (int k = 0; k < gapAfter.size(); k++) {
                result[gapAfter.get(k)] = k < gapBefore.size() ? gapBefore.get(k) : null;
            }
            gapBefore.clear();
            gapAfter.clear();
        };
        int i = 0;
        int j = 0;
        while (i < before.size() && j < after.size()) {
            if (before.get(i).equals(after.get(j))) {
                flush.run();
                result[j++] = i++;
                continue;
            }
            if (table[(i + 1) * width + j] >= table[i * width + j + 1]) gapBefore.add(i++);
            else gapAfter.add(j++);
        }
        while (i < before.size()) gapBefore.add(i++);
        while (j < after.size()) gapAfter.add(j++);
        flush.run();
        return result;
    }

    /**
     * Matches against the LF view Read shows the model, then maps offsets back to the source, so CRLF and mixed line
     * endings neither block matches nor leak into untouched regions.
     */
    private static View matchView(String source, String oldString, String newString) {
        boolean hasCr = source.contains("\r");
        String view = hasCr ? source.replace(CRLF, "\n") : source;
        String search = oldString.replace(CRLF, "\n");
        String replacement = newString.replace(CRLF, "\n");
        List<Match> exact = findOccurrences(view, search);
        // These one-to-one mappings preserve offsets into the LF view.
        List<Match> unicode = exact.isEmpty()
                ? findOccurrences(normalizeForMatch(view), normalizeForMatch(search))
                : List.of();
        List<Match> trailing = exact.isEmpty() && unicode.isEmpty() ? findLineOccurrences(view, search) : List.of();
        List<Match> found = !exact.isEmpty() ? exact : !unicode.isEmpty() ? unicode : trailing;
        if (!hasCr) return new View(found, match -> replacement);
        List<Integer> removed = new ArrayList<>();
        int index = 0;
        for (int at = source.indexOf(CRLF); at != -1; at = source.indexOf(CRLF, at + 2)) {
            removed.add(at - index);
            index++;
        }
        String fileEnding = lineEnding(source, "\n");
        List<Match> matches = new ArrayList<>();
        for (Match match : found) {
            matches.add(new Match(match.start() + countBefore(removed, match.start()),
                    match.end() + countBefore(removed, match.end())));
        }
        return new View(matches, match -> {
            String region = source.substring(match.start(), match.end());
            return withRegionEndings(region, replacement, lineEnding(region, fileEnding));
        });
    }

    /** Number of sorted positions strictly before offset. */
    private static int countBefore(List<Integer> positions, int offset) {
        int low = 0;
        int high = positions.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (positions.get(middle) < offset) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    /**
     * A short hint for an oldString miss, so the next attempt can succeed without rereading the file: newString is
     * already there (often an edit that already applied), or the lines closest to oldString, numbered like Read output.
     * Lines vote for where oldString starts when they match ignoring all whitespace; at least half must agree. Only the
     * span from the first to the last line that matched is shown, so padding oldString cannot reveal the lines after it.
     */
    private static String missHint(String source, String oldString, String newString) {
        String view = source.replace(CRLF, "\n");
        String replacement = newString.replace(CRLF, "\n");
        if (jsTrim(replacement).length() >= 20 && normalizeForMatch(view).contains(normalizeForMatch(replacement))) {
            return "newString is already in the file, so this edit may already be applied.";
        }
        Pattern distinctPattern = Pattern.compile("[\\p{L}\\p{N}]");
        List<String> lines = splitKeep(view, "\n");
        List<String> search = splitKeep(oldString.replace(CRLF, "\n"), "\n");
        Map<String, List<Integer>> positions = new HashMap<>();
        for (int index = 0; index < lines.size(); index++) {
            String value = hintKey(lines.get(index));
            if (!distinctPattern.matcher(value).find()) continue;
            positions.computeIfAbsent(value, k -> new ArrayList<>()).add(index);
        }
        Map<Integer, Integer> votes = new LinkedHashMap<>();
        int wanted = 0;
        for (int offset = 0; offset < search.size(); offset++) {
            String value = hintKey(search.get(offset));
            if (!distinctPattern.matcher(value).find()) continue;
            wanted++;
            for (int index : positions.getOrDefault(value, List.of())) {
                votes.merge(index - offset, 1, Integer::sum);
            }
        }
        int start = 0;
        int count = 0;
        for (Map.Entry<Integer, Integer> vote : votes.entrySet()) {
            if (vote.getValue() > count) {
                start = vote.getKey();
                count = vote.getValue();
            }
        }
        if (count == 0 || count * 2 < wanted) return null;
        List<Integer> matched = new ArrayList<>();
        for (int offset = 0; offset < search.size(); offset++) {
            String value = hintKey(search.get(offset));
            int index = start + offset;
            if (!value.isEmpty() && index >= 0 && index < lines.size() && hintKey(lines.get(index)).equals(value)) {
                matched.add(index);
            }
        }
        if (matched.isEmpty()) return null;
        int from = matched.get(0);
        int to = Math.min(matched.get(matched.size() - 1) + 1, from + HINT_LINES);
        List<String> out = new ArrayList<>();
        out.add("The closest lines in the file:");
        for (int index = from; index < to; index++) {
            String line = lines.get(index);
            out.add((index + 1) + ": "
                    + (line.length() > HINT_LINE_LENGTH ? line.substring(0, HINT_LINE_LENGTH) + "…" : line));
        }
        return String.join("\n", out);
    }

    private static String hintKey(String line) {
        return jsTrim(normalizeForMatch(line).replaceAll(JS_WS + "+", " "));
    }
}
