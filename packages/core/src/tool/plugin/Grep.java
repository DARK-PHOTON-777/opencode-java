package opencode.core.tool.plugin;

import effect4j.Eff;
import effect4j.Effect;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Permission;
import opencode.core.Ripgrep;
import opencode.core.plugin.Context;
import opencode.core.tool.Runtime;
import opencode.core.tool.Search;
import opencode.schema.Filesystem;

/**
 * Port of core/src/tool/plugin/grep.ts (namespace {@code GrepTool}). Model-facing file-content search leaf. Its search
 * root defaults to the active Location; matches are shown relative to the Location.
 *
 * <p>Upstream {@code Plugin} is {@link #plugin}. The output budget comes from the {@code tool_output} config entry;
 * here it is a supplier that returns null when no entry sets it, which uses {@link #DEFAULT_MAX_BYTES}.
 */
public final class Grep {
    private Grep() {}

    public static final String NAME = "grep";

    /** Upstream {@code ToolOutput.MAX_BYTES} (core/src/tool-output.ts, not ported): 50 KiB. */
    public static final int DEFAULT_MAX_BYTES = 50 * 1024;

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION =
            "Search file contents using ripgrep's regular expression syntax or literal text matching. Use it to locate "
                    + "specific code, symbols, or text patterns, and narrow searches with `path` or `include`. Returns "
                    + "matching file paths, line numbers, and line previews.";

    /** Upstream {@code Input} as a JSON Schema (the Java port has no Effect-to-JSON-Schema generator). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "pattern", Map.of("type", "string", "minLength", 1, "description",
                            "Regular expression or literal text to match in file contents."),
                    "path", Map.of("type", "string", "description",
                            "File or directory to search. Defaults to the current working directory."),
                    "include", Map.of("type", "string", "description",
                            "Glob pattern to filter files (for example, \"*.js\" or \"*.{ts,tsx}\")"),
                    "literal", Map.of("type", "boolean", "description",
                            "Treat `pattern` as exact text instead of a regular expression (default: false)."),
                    "caseSensitive", Map.of("type", "boolean", "description",
                            "Use case-sensitive matching (default: true)."),
                    "limit", Map.of("type", "integer", "minimum", 1, "description",
                            "Maximum number of matching lines to return (default: " + Search.DEFAULT_SEARCH_LIMIT + ")")),
            "required", List.of("pattern"),
            "additionalProperties", false);

    /** Upstream {@code Output = Schema.Array(FileSystem.Match)} as a JSON Schema. */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of(
            "type", "array",
            "items", Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "entry", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "path", Map.of("type", "string"),
                                            "type", Map.of("type", "string", "enum", List.of("file", "directory"))),
                                    "required", List.of("path", "type"),
                                    "additionalProperties", false),
                            "line", Map.of("type", "integer", "minimum", 1),
                            "offset", Map.of("type", "integer", "minimum", 0),
                            "text", Map.of("type", "string"),
                            "submatches", Map.of(
                                    "type", "array",
                                    "items", Map.of(
                                            "type", "object",
                                            "properties", Map.of(
                                                    "text", Map.of("type", "string"),
                                                    "start", Map.of("type", "integer", "minimum", 0),
                                                    "end", Map.of("type", "integer", "minimum", 0)),
                                            "required", List.of("text", "start", "end"),
                                            "additionalProperties", false))),
                    "required", List.of("entry", "line", "offset", "text", "submatches"),
                    "additionalProperties", false));

    /** Upstream {@code Input.Type}: every field but {@code pattern} may be null. */
    public record Input(String pattern, String path, String include, Boolean literal, Boolean caseSensitive,
            Integer limit) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            Object limit = map.get("limit");
            return new Input((String) map.get("pattern"), (String) map.get("path"), (String) map.get("include"),
                    (Boolean) map.get("literal"), (Boolean) map.get("caseSensitive"),
                    limit == null ? null : ((Number) limit).intValue());
        }
    }

    /** Result of {@link #render}: the text and whether it had to cut matches. */
    public record Rendered(String content, boolean truncated) {}

    private static String notice(int shown) {
        return "(Results are truncated: showing first " + shown
                + " results. Consider using a more specific path or pattern.)";
    }

    /** Upstream {@code note}: the note on a line whose preview hides matches. */
    private static String note(Filesystem.Match match) {
        int count = match.submatches().size();
        if (count < 2 || match.text().length() <= Ripgrep.MAX_LINE_CHARS) return "";
        return " (" + (count < Ripgrep.MAX_SUBMATCHES ? String.valueOf(count) : count + "+")
                + " matches, showing the first)";
    }

    /**
     * Upstream {@code render}: whole matches up to the tool output byte limit, leaving room for the truncation notice.
     * Matches of one file share a header line.
     */
    public static Rendered render(List<Filesystem.Match> matches, boolean truncated, Integer maxBytes) {
        int limit = maxBytes == null ? DEFAULT_MAX_BYTES : maxBytes;
        List<String> lines = new ArrayList<>();
        lines.add(matches.isEmpty() ? "No matches found" : "Found " + matches.size() + " matches");
        long budget = limit - Ripgrep.utf8Length("\n\n" + notice(matches.size()));
        long bytes = Ripgrep.utf8Length(lines.get(0));
        String current = "";
        int shown = 0;
        for (Filesystem.Match match : matches) {
            String path = match.entry().path();
            List<String> next = new ArrayList<>();
            if (!current.equals(path)) {
                if (!current.isEmpty()) next.add("");
                next.add(path + ":");
            }
            next.add("  Line " + match.line() + note(match) + ": " + match.text());
            long size = 0;
            for (String line : next) size += Ripgrep.utf8Length(line) + 1;
            if (bytes + size > budget) break;
            bytes += size;
            lines.addAll(next);
            current = path;
            shown++;
        }
        boolean cut = truncated || shown < matches.size();
        if (cut) {
            lines.add("");
            lines.add(notice(shown));
        }
        return new Rendered(String.join("\n", lines), cut);
    }

    /** Upstream {@code toModelContent}: the rendered text for matches. */
    public static String toModelContent(List<Filesystem.Match> matches, boolean truncated) {
        return render(matches, truncated, null).content();
    }

    /**
     * Upstream {@code execute}: resolves the search root, checks it, asks for approval and runs the bounded search,
     * then renders the output. Failures are {@link Runtime.Failure} values, or the permission settlement.
     */
    public static Effect<Search.Result, Object> execute(Ripgrep.Service ripgrep, String location,
            FileAccess.Service access, Permission.Service permission, Supplier<Integer> toolOutputMaxBytes, Input input,
            FileAccess.Invocation context) {
        return Eff.gen(() -> {
            String display = input.path() == null ? "." : input.path();
            FileAccess.Target target = Eff.await(access.resolve(display, null));
            Eff.await(Search.available(target.environment()));
            Eff.await(access.authorizeExternal(List.of(target), context));
            Map<String, Object> requestMetadata = new LinkedHashMap<>();
            requestMetadata.put("root", ".");
            if (input.path() != null) requestMetadata.put("path", input.path());
            if (input.include() != null) requestMetadata.put("include", input.include());
            if (input.literal() != null) requestMetadata.put("literal", input.literal());
            if (input.caseSensitive() != null) requestMetadata.put("caseSensitive", input.caseSensitive());
            if (input.limit() != null) requestMetadata.put("limit", input.limit());
            Eff.await(permission.assertPermission(Permission.request(context, NAME, List.of(input.pattern()),
                    List.of("*"), requestMetadata)));
            String root = target.absolute();
            String type = Eff.await(Search.pathType(target.environment().files(), root, display));
            String cwd = "directory".equals(type) ? root : Path.of(root).getParent().toString();
            String file = "file".equals(type) ? Path.of(root).getFileName().toString() : null;
            long limit = input.limit() == null ? Search.DEFAULT_SEARCH_LIMIT : input.limit();
            Search.Bounded<Filesystem.Match> result = Eff.await(Search.bounded(limit, fetch -> ripgrep.grep(
                    new Ripgrep.GrepInput(target.environment(), cwd, input.pattern(), file, input.include(),
                            input.literal(), input.caseSensitive(), fetch))));
            List<Filesystem.Match> matches = new ArrayList<>();
            List<Filesystem.Match> absolute = new ArrayList<>();
            for (Filesystem.Match match : result.items()) {
                String relative = Search.relativeFrom(location, cwd, match.entry().path());
                matches.add(withPath(match, relative));
                absolute.add(withPath(match, Search.absoluteFrom(location, relative)));
            }
            Rendered rendered = render(absolute, result.truncated(), toolOutputMaxBytes.get());
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("matches", matches.size());
            metadata.put("truncated", rendered.truncated());
            return new Search.Result(matches, rendered.content(), metadata);
        }).<Object>mapError(error -> {
            if (error instanceof Runtime.Failure failure) return failure;
            if (error instanceof Ripgrep.InvalidGlobError invalid) {
                return new Runtime.Failure("Invalid glob in include " + invalid.message(), error);
            }
            if (error instanceof Ripgrep.InvalidPatternError invalid) {
                return new Runtime.Failure("Invalid regex pattern: " + invalid.message(), error);
            }
            return new Runtime.Failure("Unable to grep for " + input.pattern(), error);
        });
    }

    private static Filesystem.Match withPath(Filesystem.Match match, String path) {
        return new Filesystem.Match(new Filesystem.Entry(path, match.entry().type()), match.line(), match.offset(),
                match.text(), match.submatches());
    }

    /** The tool as the opencode.ai runtime runs it; {@code invocation} maps a call to its session and call ids. */
    public static Tool tool(Ripgrep.Service ripgrep, String location, FileAccess.Service access,
            Permission.Service permission, Supplier<Integer> toolOutputMaxBytes,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, DESCRIPTION, INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(ripgrep, location, access, permission, toolOutputMaxBytes,
                        Input.from(input), invocation.apply(context))
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the grep tool with the host, with Code Mode off. Defects are not expected
     * from registration, so they die.
     */
    public static Effect<Void, Object> plugin(Context ctx, Ripgrep.Service ripgrep, String location,
            FileAccess.Service access, Permission.Service permission, Supplier<Integer> toolOutputMaxBytes,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return ctx.tool().transform(editor -> editor.add(
                tool(ripgrep, location, access, permission, toolOutputMaxBytes, invocation),
                new Context.Options(Boolean.FALSE, null)))
                .orDie();
    }
}
