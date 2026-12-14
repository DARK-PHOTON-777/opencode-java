package opencode.core.tool.plugin;

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Permission;
import opencode.core.Ripgrep;
import opencode.core.plugin.Context;
import opencode.core.tool.Runtime;
import opencode.core.tool.Search;
import opencode.schema.Filesystem;

/**
 * Port of core/src/tool/plugin/glob.ts (namespace {@code GlobTool}). Model-facing file-path search leaf. Its search
 * root defaults to the active Location; results are shown relative to the Location.
 *
 * <p>Upstream {@code Plugin} is {@link #plugin}. The Java tool executor returns only the entries; the model text and
 * metadata are in {@link #execute}'s {@link Search.Result}, as upstream returns them.
 */
public final class Glob {
    private Glob() {}

    public static final String NAME = "glob";

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION =
            "Search file paths using a glob pattern (examples: \"**/*.ts\", \"src/**/*.tsx\").";

    /** Upstream {@code Input} as a JSON Schema (the Java port has no Effect-to-JSON-Schema generator). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "pattern", Map.of("type", "string", "description", "Glob pattern to match files against"),
                    "path", Map.of("type", "string", "description",
                            "Directory to search. Defaults to the current working directory."),
                    "hidden", Map.of("type", "boolean", "description",
                            "Include hidden files and directories (default: false)."),
                    "limit", Map.of("type", "integer", "minimum", 1, "description",
                            "Maximum number of matching files to return (default: "
                                    + Search.DEFAULT_SEARCH_LIMIT + ")")),
            "required", List.of("pattern"),
            "additionalProperties", false);

    /** Upstream {@code Output = Schema.Array(FileSystem.Entry)} as a JSON Schema. */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of(
            "type", "array",
            "items", Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "path", Map.of("type", "string"),
                            "type", Map.of("type", "string", "enum", List.of("file", "directory"))),
                    "required", List.of("path", "type"),
                    "additionalProperties", false));

    /** Upstream {@code Input.Type}: {@code path}, {@code hidden} and {@code limit} may be null. */
    public record Input(String pattern, String path, Boolean hidden, Integer limit) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            Object limit = map.get("limit");
            return new Input((String) map.get("pattern"), (String) map.get("path"), (Boolean) map.get("hidden"),
                    limit == null ? null : ((Number) limit).intValue());
        }
    }

    /**
     * Upstream {@code toModelContent}: one line per path, or {@code No files found}, plus a truncation notice when
     * {@code truncated}.
     */
    public static String toModelContent(List<Filesystem.Entry> entries, boolean truncated) {
        List<String> lines = new ArrayList<>();
        if (entries.isEmpty()) lines.add("No files found");
        else for (Filesystem.Entry entry : entries) lines.add(entry.path());
        if (truncated) {
            lines.add("");
            lines.add("(Results are truncated: showing first " + entries.size()
                    + " results. Consider using a more specific path or pattern.)");
        }
        return String.join("\n", lines);
    }

    /**
     * Upstream {@code execute}: resolves the search root, checks it, asks for approval and runs the bounded search.
     * Failures are {@link Runtime.Failure} values, or the permission settlement.
     */
    public static Effect<Search.Result, Object> execute(Ripgrep.Service ripgrep, String location,
            FileAccess.Service access, Permission.Service permission, Input input, FileAccess.Invocation context) {
        return Eff.gen(() -> {
            String searchPath = input.path() == null || "undefined".equals(input.path()) || "null".equals(input.path())
                    ? null : input.path();
            String display = searchPath == null ? "." : searchPath;
            FileAccess.Target target = Eff.await(access.resolve(display, "directory"));
            Eff.await(Search.available(target.environment()));
            Eff.await(access.authorizeExternal(List.of(target), context));
            Map<String, Object> requestMetadata = new LinkedHashMap<>();
            requestMetadata.put("root", display);
            if (searchPath != null) requestMetadata.put("path", searchPath);
            if (input.hidden() != null) requestMetadata.put("hidden", input.hidden());
            if (input.limit() != null) requestMetadata.put("limit", input.limit());
            Eff.await(permission.assertPermission(Permission.request(context, NAME, List.of(input.pattern()),
                    List.of("*"), requestMetadata)));
            String type = Eff.await(Search.pathType(target.environment().files(), target.absolute(), display));
            if (!"directory".equals(type)) {
                throw new Eff.Failed(new Runtime.Failure("Search path is not a directory: " + display, null));
            }
            String root = target.absolute();
            long limit = input.limit() == null ? Search.DEFAULT_SEARCH_LIMIT : input.limit();
            Search.Bounded<Filesystem.Entry> result = Eff.await(Search.bounded(limit, fetch -> ripgrep.glob(
                    new Ripgrep.GlobInput(target.environment(), root, input.pattern(), fetch, input.hidden(), null))));
            List<Filesystem.Entry> entries = new ArrayList<>();
            for (Filesystem.Entry entry : result.items()) {
                entries.add(new Filesystem.Entry(Search.relativeFrom(location, root, entry.path()), entry.type()));
            }
            List<Filesystem.Entry> shown = new ArrayList<>();
            for (Filesystem.Entry entry : entries) {
                shown.add(new Filesystem.Entry(Search.absoluteFrom(location, entry.path()), entry.type()));
            }
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("count", entries.size());
            metadata.put("truncated", result.truncated());
            return new Search.Result(entries, toModelContent(shown, result.truncated()), metadata);
        }).<Object>mapError(error -> error instanceof Ripgrep.InvalidGlobError invalid
                ? new Runtime.Failure("Invalid glob in pattern " + invalid.message(), error)
                : Runtime.toolFailure("Unable to find files matching " + input.pattern()).apply(error));
    }

    /** The tool as the opencode.ai runtime runs it; {@code invocation} maps a call to its session and call ids. */
    public static Tool tool(Ripgrep.Service ripgrep, String location, FileAccess.Service access,
            Permission.Service permission, Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, DESCRIPTION, INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(ripgrep, location, access, permission, Input.from(input),
                        invocation.apply(context))
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the glob tool with the host, with Code Mode off. Defects are not expected
     * from registration, so they die.
     */
    public static Effect<Void, Object> plugin(Context ctx, Ripgrep.Service ripgrep, String location,
            FileAccess.Service access, Permission.Service permission,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return ctx.tool().transform(editor -> editor.add(
                tool(ripgrep, location, access, permission, invocation),
                new Context.Options(Boolean.FALSE, null)))
                .orDie();
    }
}
