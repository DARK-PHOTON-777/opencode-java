package opencode.core.tool.plugin;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import java.nio.file.Paths;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Permission;
import opencode.core.environment.Files.Files_;
import opencode.core.plugin.Context;
import opencode.core.tool.ReadFilesystem;
import opencode.core.tool.ReadFilesystem.DirectoryContent;
import opencode.core.tool.ReadFilesystem.DirectoryOffsetError;
import opencode.core.tool.ReadFilesystem.Media;
import opencode.core.tool.ReadFilesystem.MediaIngestLimitError;
import opencode.core.tool.ReadFilesystem.OversizedLine;
import opencode.core.tool.ReadFilesystem.PageInput;
import opencode.core.tool.ReadFilesystem.PathKindError;
import opencode.core.tool.ReadFilesystem.TextPage;
import opencode.core.tool.ReadFilesystem.BinaryFileError;
import opencode.core.tool.Runtime;
import opencode.schema.Environment.DirEntry;

/**
 * Port of core/src/tool/plugin/read.ts (namespace {@code ReadTool}). The model-facing read tool: text, directories,
 * images and PDFs, with suggestions for missing paths and virtual {@code skill://} addresses.
 *
 * <p>Upstream {@code Plugin} is {@link #plugin}. Upstream services become the narrow {@link Deps} interfaces; the plugin
 * host is {@link Context}. {@code execute} returns {@link Result} with the upstream {@code output}, {@code content} and
 * {@code metadata} fields. The upstream {@code path} rules are POSIX (the only platform this port runs on).
 */
public final class Read {
    private Read() {}

    public static final String NAME = "read";

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION = "Read the contents of a file or directory. Supports text files, images, and PDFs. "
            + "Each text line is prefixed by its 1-based line number as <line>: <content>. The prefix is for reference and is not part of the file content. Directory entries are returned one per line. "
            + "Use offset and limit to read large files or directories in sections. Prefer one larger read over many small slices, and use grep to find specific content in large files.";

    /** The Code Mode description, verbatim from upstream. */
    public static final String CODEMODE_DESCRIPTION = "Read a file or directory: text, images, and PDFs. "
            + "An image or PDF is attached to the execute result even if the program doesn't return it. "
            + "A call returns one page, at most " + ReadFilesystem.MAX_READ_LINES + " lines or "
            + ReadFilesystem.MAX_READ_BYTES / 1024 + " KB, and `next` is where the following page starts. "
            + "Use `Bun.file` to read files without these limits.";

    /** The description the tool is registered with for the given mode (upstream {@code description(codemode)}). */
    public static String description(boolean codemode) {
        return codemode ? CODEMODE_DESCRIPTION : DESCRIPTION;
    }

    /** Upstream {@code Input} as a JSON Schema (the Java port has no Effect-to-JSON-Schema generator). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "path", Map.of("type", "string", "description", "File or directory to read"),
                    "offset", Map.of("type", "integer",
                            "description", "The line or directory entry to start reading from (1-based)"),
                    "limit", Map.of("type", "integer", "minimum", 0,
                            "description", "The maximum number of lines or directory entries to read (defaults to and capped at 2000)")),
            "required", List.of("path"),
            "additionalProperties", false);

    /** Upstream {@code Output}, a union of text, directory and media. Hand-written (see the status file). */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of("anyOf", List.of(
            Map.of("type", "object",
                    "properties", Map.of(
                            "type", Map.of("const", "text"),
                            "offset", Map.of("type", "integer", "minimum", 1),
                            "next", Map.of("type", "integer", "minimum", 1,
                                    "description", "The line to continue reading from. Absent when the content reaches the end of the file."),
                            "content", Map.of("type", "string")),
                    "required", List.of("type", "offset", "content"),
                    "additionalProperties", false),
            Map.of("type", "object",
                    "properties", Map.of(
                            "type", Map.of("const", "directory"),
                            "next", Map.of("type", "integer", "minimum", 1,
                                    "description", "The entry to continue reading from. Absent when the listing reaches the last entry."),
                            "entries", Map.of("type", "array", "items", Map.of("type", "string"))),
                    "required", List.of("type", "entries"),
                    "additionalProperties", false),
            Map.of("type", "object",
                    "properties", Map.of(
                            "type", Map.of("const", "media"),
                            "mime", Map.of("type", "string"),
                            "name", Map.of("type", "string"),
                            "uri", Map.of("type", "string")),
                    "required", List.of("type", "mime", "uri"),
                    "additionalProperties", false)));

    /** Upstream {@code Input.Type}. */
    public record Input(String path, Integer offset, Integer limit) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Input((String) map.get("path"), (Integer) map.get("offset"), (Integer) map.get("limit"));
        }

        PageInput page() {
            return new PageInput(offset, limit);
        }
    }

    /**
     * Upstream {@code execute} result: {@code output} is the JSON output, {@code content} the model content (a string for
     * text and directories, a list of parts for media), {@code metadata} carries {@code truncated}.
     */
    public record Result(Map<String, Object> output, Object content, Map<String, Object> metadata) {}

    /** Upstream {@code Skill.Error} tagged {@code Skill.LoadError}, as the skill backend reports it. */
    public record LoadError(String message) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.LoadError";
        }
    }

    /** Narrow upstream {@code Skill} surface the read tool uses (the Skill service is not ported here). */
    public interface Skills {
        /** Upstream {@code Skill.Address}: the skill id, the full {@code skill://} uri and the file inside it, if any. */
        record Address(String id, String uri, String file) {}

        /** Upstream {@code Skill.approval(id)}: the permission resources and save patterns for the skill. */
        record Approval(List<String> resources, List<String> save) {}

        /** Upstream {@code Skill.isUri(path)}. */
        boolean isUri(String path);

        /** Upstream {@code Skill.parseAddress(path)}, or null when it does not parse. */
        Address parseAddress(String path);

        /** Upstream {@code Skill.locate(skill)._tag} for a skill id, or null when the skill is unknown. */
        String locate(String id);

        /** Upstream {@code Skill.manifest}. */
        String manifest();

        /** Upstream {@code skills.files(id)}, or null when the skill has no file list. */
        List<String> files(String id);

        /** Upstream {@code skills.read(id, file)}; fails with a {@link LoadError}. */
        Effect<byte[], Object> read(String id, String file);

        /** Upstream {@code skills.approval(id)}. */
        Approval approval(String id);
    }

    /** Narrow upstream {@code SessionInstructions.discover} (the session module is not ported here). */
    public interface Instructions {
        /** Discovers nearby instruction files for a read; failures never fail the read. */
        Effect<Void, Object> discover(String sessionID, FileAccess.Target target, String workingDirectory,
                boolean isDirectory, List<String> names);
    }

    /** Everything the read tool needs from its host, as narrow interfaces. */
    public interface Deps {
        FileAccess.Service access();

        Permission.Service permission();

        Skills skills();

        Instructions instructions();

        /** Upstream {@code InstructionDiscovery.filenames(discovery)}. */
        List<String> instructionFilenames();

        /** Upstream {@code Environment.Service.id} of this server's local environment. */
        String localEnvironmentID();

        /** Absolute path of the current working directory (upstream {@code workingDirectoryResolver}). */
        String workingDirectory();

        /** A fresh in-memory files backend (upstream {@code Environment.makeFiles(Environment.makeMemoryDriver())}). */
        Files_ memoryFiles();
    }

    /** Upstream {@code Missing}: a read whose path did not resolve. */
    record Missing(String input, FileAccess.Target requested, FileAccess.Invocation context) {}

    /** The read outcome before output mapping: the page, the file it came from and the path it is shown as. */
    record Outcome(ReadFilesystem.Result output, FileAccess.Target target, String path) {}

    /** Upstream {@code execute}: reads through {@code deps}; failures are {@link Runtime.Failure} values. */
    public static Effect<Result, Object> execute(Deps deps, Input input, FileAccess.Invocation context, boolean codemode) {
        return Eff.<Result, Object>gen(() -> {
            try {
                return finish(run(deps, input, context), input, codemode);
            } catch (Eff.Failed failed) {
                throw new Eff.Failed(mapFailure(failed.error(), input.path()));
            }
        });
    }

    /** The tool as the opencode.ai runtime runs it. {@code invocation} maps a call to its session and call ids. */
    public static Tool tool(Deps deps, Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, description(false), INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(deps, Input.from(input), invocation.apply(context), false)
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the read tool with the plugin host. Code Mode gets the pinned entry when
     * {@code fullCodemode} is on.
     */
    public static Effect<Void, Object> plugin(Context context, Deps deps, boolean fullCodemode,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        Tool tool = tool(deps, invocation);
        Context.Options options = fullCodemode
                ? new Context.Options(new Context.Codemode(true, description(true), true), null)
                : new Context.Options(Boolean.FALSE, null);
        return context.tool().transform(editor -> editor.add(tool, options)).orDie();
    }

    // ---- the read itself ------------------------------------------------------------------------------------------

    private static Outcome run(Deps deps, Input input, FileAccess.Invocation context) {
        String workingDirectory = deps.workingDirectory();
        if (input.limit() != null && input.limit() == 0) {
            throw new Eff.Failed(new Runtime.Failure("Limit must be a positive integer", null));
        }
        if (deps.skills().isUri(input.path())) return readSkill(deps, input, context);

        FileAccess.Target requested = Eff.await(deps.access().authorizeRead(input.path(), context, null));
        Outcome outcome;
        try {
            outcome = new Outcome(Eff.await(readTarget(requested, input)), requested, input.path());
        } catch (Eff.Failed failed) {
            if (!Tagged.isTagged(failed.error(), "Environment.NotFound")) throw failed;
            outcome = recover(deps, input, context, requested);
        }
        Eff.await(deps.instructions().discover(context.sessionID(), outcome.target(), workingDirectory,
                outcome.output() instanceof DirectoryContent, deps.instructionFilenames()).exit());
        return outcome;
    }

    /** Upstream {@code catchIf(NotFound)}: a unique same-folder file whose name differs only in look-alike characters. */
    private static Outcome recover(Deps deps, Input input, FileAccess.Invocation context, FileAccess.Target requested) {
        String alternate;
        try {
            alternate = alternatePath(requested);
        } catch (Eff.Failed ignored) {
            alternate = null;
        }
        if (alternate == null) throw new Eff.Failed(missing(deps, new Missing(input.path(), requested, context)));
        FileAccess.Target target = Eff.await(deps.access().authorizeRead(alternate, context, requested));
        ReadFilesystem.Result content;
        try {
            content = Eff.await(readTarget(target, input));
        } catch (Eff.Failed failed) {
            if (!Tagged.isTagged(failed.error(), "Environment.NotFound")) throw failed;
            throw new Eff.Failed(missing(deps, new Missing(input.path(), requested, context)));
        }
        if (content instanceof DirectoryContent) {
            throw new Eff.Failed(missing(deps, new Missing(input.path(), requested, context)));
        }
        // Shown as written, by the rules of the machine the file is on.
        return new Outcome(content, target, joinPath(dirname(input.path()), basename(alternate)));
    }

    private static Outcome readSkill(Deps deps, Input input, FileAccess.Invocation context) {
        Skills skills = deps.skills();
        Skills.Address parsed = skills.parseAddress(input.path());
        if (parsed == null) throw new Eff.Failed(notFound(input.path()));
        String id = parsed.id();
        if (!"virtual".equals(skills.locate(id))) throw new Eff.Failed(notFound(input.path()));
        List<String> files = new ArrayList<>();
        files.add(skills.manifest());
        List<String> listed = skills.files(id);
        if (listed != null) files.addAll(listed);
        Skills.Approval approval = skills.approval(id);
        Eff.await(deps.permission().assertPermission(
                Permission.request(context, "skill", approval.resources(), approval.save(), null)));
        Eff.await(deps.permission().assertPermission(
                Permission.request(context, "read", List.of(parsed.uri()), List.of("*"), null)));
        Files_ virtualFs = deps.memoryFiles();
        // Only the requested file is loaded. The rest stay empty, which is enough for directory listings.
        for (String file : files) {
            byte[] bytes;
            if (file.equals(parsed.file())) {
                try {
                    bytes = Eff.await(skills.read(id, file));
                } catch (Eff.Failed failed) {
                    if (Tagged.isTagged(failed.error(), "Skill.LoadError")) {
                        throw new Eff.Failed(new Runtime.Failure("Unable to read " + input.path() + ": "
                                + ((LoadError) failed.error()).message(), null));
                    }
                    throw new Eff.Failed(new Runtime.Failure("File not found: " + input.path(), null));
                }
            } else {
                bytes = new byte[0];
            }
            Eff.await(virtualFs.write("/" + file, bytes));
        }
        ReadFilesystem.Result output;
        try {
            output = Eff.await(ReadFilesystem.read(virtualFs, "/" + (parsed.file() == null ? "" : parsed.file()),
                    input.path(), input.page()));
        } catch (Eff.Failed failed) {
            if (Tagged.isTagged(failed.error(), "Environment.NotFound")) throw new Eff.Failed(notFound(input.path()));
            throw failed;
        }
        return new Outcome(output, null, input.path());
    }

    private static Effect<ReadFilesystem.Result, Object> readTarget(FileAccess.Target target, Input input) {
        return ReadFilesystem.read(target.environment().files(), target.absolute(), target.resource(), input.page());
    }

    private static Runtime.Failure notFound(String input) {
        return new Runtime.Failure("File not found: " + input, null);
    }

    private static Result finish(Outcome outcome, Input input, boolean codemode) {
        ReadFilesystem.Result output = outcome.output();
        TextPage page = output instanceof TextPage text ? text : null;
        // A script gets exact file text, so a line too large for a page fails its read instead.
        if (page != null && page.oversized() != null && codemode) {
            throw new Eff.Failed(new Runtime.Failure(tooLarge(page.oversized(), page.next()), null));
        }
        boolean truncated = !(output instanceof Media)
                && (nextOf(output) != null || (page != null && page.oversized() != null));
        return new Result(outputOf(output), toModelContent(outcome.path(), input.offset(), output),
                orderedMap("truncated", truncated));
    }

    /** Upstream {@code mapError}: a {@link Runtime.Failure} stays as is; the known read errors keep their message. */
    private static Runtime.Failure mapFailure(Object error, String path) {
        if (error instanceof Runtime.Failure failure) return failure;
        String message = error instanceof BinaryFileError || error instanceof MediaIngestLimitError
                || error instanceof PathKindError || error instanceof DirectoryOffsetError
                ? messageOf(error)
                : "Unable to read " + path;
        return new Runtime.Failure(message, error);
    }

    private static String messageOf(Object error) {
        if (error instanceof BinaryFileError e) return e.message();
        if (error instanceof MediaIngestLimitError e) return e.message();
        if (error instanceof PathKindError e) return e.message();
        return ((DirectoryOffsetError) error).message();
    }

    private static Integer nextOf(ReadFilesystem.Result output) {
        if (output instanceof TextPage text) return text.next();
        if (output instanceof DirectoryContent directory) return directory.next();
        return null;
    }

    /** Upstream {@code toOutput}: the output schema has no line count or oversized field. */
    static Map<String, Object> outputOf(ReadFilesystem.Result output) {
        if (output instanceof Media media) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", "media");
            map.put("uri", media.uri());
            map.put("mime", media.mime());
            map.put("name", media.name());
            return map;
        }
        if (output instanceof DirectoryContent) return output.toMap();
        TextPage text = (TextPage) output;
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "text");
        map.put("offset", text.offset());
        map.put("content", text.content());
        if (text.next() != null) map.put("next", text.next());
        return map;
    }

    /**
     * Upstream {@code toModelContent}: the text a model reads for a page. Text and directories are strings; media is a list
     * of parts (a text note and the file).
     */
    public static Object toModelContent(String path, Integer offset, ReadFilesystem.Result output) {
        if (output instanceof Media media) {
            List<Map<String, Object>> parts = new ArrayList<>();
            parts.add(Map.of("type", "text", "text", mediaKind(media.mime()) + " read successfully"));
            parts.add(Map.of("type", "file",
                    "uri", "data:" + media.mime() + ";base64," + ReadFilesystem.base64(media.bytes()),
                    "mime", media.mime(), "name", path));
            return parts;
        }
        if (output instanceof DirectoryContent directory) {
            int start = offset == null || offset == 0 ? 1 : offset;
            List<String> content = new ArrayList<>();
            content.add(directory.entries().isEmpty()
                    ? "Read directory " + path + ", 0 entries"
                    : "Read directory " + path + ", entries " + start + "-" + (start + directory.entries().size() - 1));
            content.addAll(directory.entries());
            if (directory.next() != null) {
                content.add("[Output truncated. Continue reading with offset: " + directory.next() + "]");
            }
            return String.join("\n", content);
        }
        TextPage text = (TextPage) output;
        int start = text.offset();
        // A page that starts before the requested offset is the file's tail, returned for an offset past the end.
        boolean pastEnd = offset != null && start < offset;
        if (text.oversized() != null) {
            OversizedLine oversized = text.oversized();
            List<String> content = new ArrayList<>();
            content.add("Read file " + path + ", line " + oversized.line()
                    + (pastEnd ? " (offset " + offset + " is past the end; the file has " + oversized.line() + " "
                            + (oversized.line() == 1 ? "line" : "lines") + ")" : ""));
            content.add(oversized.line() + ": [line " + oversized.line() + " is " + size(oversized.bytes())
                    + "; only its first " + excerptChars() + " characters are shown below]");
            content.add(oversized.excerpt());
            if (text.next() != null) content.add("[Output truncated. Continue reading with offset: " + text.next() + "]");
            return String.join("\n", content);
        }
        // Whole-file content keeps its final newline and a selected trailing blank line is an empty last
        // line, so the line count decides which pieces are lines.
        String[] split = text.content().split("\n", -1);
        int take = text.lineCount() == 0 ? 0 : Math.min(text.lineCount(), split.length);
        int total = start + take - 1;
        List<String> content = new ArrayList<>();
        content.add((take == 0 ? "Read file " + path + ", 0 lines" : "Read file " + path + ", lines " + start + "-" + total)
                + (pastEnd ? " (offset " + offset + " is past the end; the file has " + total + " "
                        + (total == 1 ? "line" : "lines") + ")" : ""));
        for (int index = 0; index < take; index++) content.add((start + index) + ": " + split[index]);
        if (text.next() != null) content.add("[Output truncated. Continue reading with offset: " + text.next() + "]");
        return String.join("\n", content);
    }

    private static String excerptChars() {
        return String.format(Locale.US, "%,d", ReadFilesystem.EXCERPT_CHARS);
    }

    private static String mediaKind(String mime) {
        if (mime.equals("application/pdf")) return "PDF";
        if (mime.startsWith("audio/")) return "Audio";
        if (mime.startsWith("video/")) return "Video";
        return "Image";
    }

    private static String size(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(Locale.ROOT, "%.1f", bytes / 1024.0 / 1024.0) + " MB";
        return (long) Math.ceil(bytes / 1024.0) + " KB";
    }

    private static String tooLarge(OversizedLine line, Integer next) {
        return "Line " + line.line() + " is " + size(line.bytes()) + ", more than the "
                + size(ReadFilesystem.MAX_READ_BYTES) + " one read returns, so it isn't shown."
                + (next == null ? "" : " Continue reading with offset: " + next + ".");
    }

    // ---- suggestions for a missing path ----------------------------------------------------------------------------

    /** Upstream {@code alternatePath}: the one same-folder file whose canonical name matches, or null. */
    private static String alternatePath(FileAccess.Target target) {
        String dir = dirname(target.absolute());
        String base = canonical(basename(target.absolute()));
        List<DirEntry> entries = Eff.await(target.environment().files().list(dir));
        List<DirEntry> matches = new ArrayList<>();
        for (DirEntry entry : entries) {
            if ("file".equals(entry.type()) && canonical(entry.name()).equals(base)) matches.add(entry);
        }
        if (matches.size() != 1) return null;
        return joinPath(dir, matches.get(0).name());
    }

    /** Upstream {@code listing}: the folder's entry names, or missing (NotFound), or unknown (any other failure). */
    private record Listing(String type, List<String> names) {}

    private static Listing listing(Files_ files, String path) {
        try {
            List<String> names = new ArrayList<>();
            for (DirEntry entry : Eff.await(files.list(path))) names.add(entry.name());
            return new Listing("found", names);
        } catch (Eff.Failed failed) {
            return new Listing(Tagged.isTagged(failed.error(), "Environment.NotFound") ? "missing" : "unknown", null);
        }
    }

    /** Upstream {@code reroot}: a path written from the wrong root, checked as one path. Failures mean no suggestion. */
    private static List<String> reroot(Deps deps, Missing miss) {
        try {
            return rerootNow(deps, miss);
        } catch (Eff.Failed failed) {
            return List.of();
        }
    }

    private static List<String> rerootNow(Deps deps, Missing miss) {
        String root = deps.workingDirectory();
        // A machine's path is not this server's path to reroot, even when the text happens to sit under the Location.
        if (!miss.requested().environment().id().equals(deps.localEnvironmentID())) return List.of();
        String absolute = miss.requested().absolute();
        if (contains(root, absolute) || !contains(dirname(root), absolute)) return List.of();
        FileAccess.Target target = Eff.await(deps.access().resolve(
                joinPath(root, relative(dirname(root), absolute)), null));
        if (!Eff.await(opencode.core.environment.Files.exists(target.environment().files(), target.absolute()))) {
            return List.of();
        }
        boolean readable = Eff.await(deps.permission().allows(
                Permission.request(miss.context(), "read", List.of(target.resource()), List.of("*"), null)));
        if (!readable) return List.of();
        return List.of(miss.input().startsWith("/") || miss.input().startsWith("~/") ? target.absolute() : target.resource());
    }

    private static List<String> didYouMean(List<String> suggestions) {
        if (suggestions.isEmpty()) return List.of();
        return List.of("Did you mean one of these?\n" + String.join("\n", suggestions.subList(0, Math.min(3, suggestions.size()))));
    }

    /**
     * Upstream {@code missingFolder}: a missing folder usually means a removed worktree, a moved directory, or a relative path
     * resolved from the wrong place, so name the first missing folder and its nearest existing parent.
     */
    private static Runtime.Failure missingFolder(Missing miss, String folder, List<String> moved) {
        Files_ files = miss.requested().environment().files();
        String child = folder;
        String parent = dirname(folder);
        while (!parent.equals(child)) {
            Listing found = listing(files, parent);
            if (found.type().equals("unknown")) break;
            if (found.type().equals("found")) {
                List<String> suggestions = new ArrayList<>(moved);
                for (String entry : similar(found.names(), basename(child))) suggestions.add(joinPath(parent, entry));
                List<String> parts = new ArrayList<>();
                parts.add("File not found: " + miss.input());
                parts.add("The folder " + child + " does not exist. The nearest folder that does is " + parent + ".");
                parts.addAll(didYouMean(suggestions));
                return new Runtime.Failure(String.join("\n\n", parts), null);
            }
            child = parent;
            parent = dirname(parent);
        }
        List<String> parts = new ArrayList<>();
        parts.add("File not found: " + miss.input());
        parts.addAll(didYouMean(moved));
        return new Runtime.Failure(String.join("\n\n", parts), null);
    }

    /** Upstream {@code missing}: the failure for a path that did not resolve, with suggestions. */
    private static Runtime.Failure missing(Deps deps, Missing miss) {
        List<String> moved = reroot(deps, miss);
        // The folders are the requested machine's, by its own path rules.
        String folder = dirname(miss.requested().absolute());
        Listing found = listing(miss.requested().environment().files(), folder);
        if (found.type().equals("missing")) return missingFolder(miss, folder, moved);
        List<String> suggestions = new ArrayList<>(moved);
        if (found.type().equals("found")) {
            for (String entry : similar(found.names(), basename(miss.input()))) {
                suggestions.add(joinPath(dirname(miss.input()), entry));
            }
        }
        List<String> parts = new ArrayList<>();
        parts.add("File not found: " + miss.input());
        parts.addAll(didYouMean(suggestions));
        return new Runtime.Failure(String.join("\n\n", parts), null);
    }

    /**
     * Upstream {@code similar}: ranks a folder's entries against a missing name: same name ignoring case, then same stem with
     * another extension, then one containing the other, then a typo in the stem. At most three.
     */
    static List<String> similar(List<String> names, String requested) {
        String name = requested.toLowerCase(Locale.ROOT);
        String wanted = stem(name);
        int typos = wanted.length() < 3 ? 0 : wanted.length() < 5 ? 1 : 2;
        List<Ranked> ranked = new ArrayList<>();
        for (String entry : names) {
            if (entry.equals(requested)) continue;
            String candidate = entry.toLowerCase(Locale.ROOT);
            Integer rank = tier(candidate, name, wanted, typos);
            if (rank != null) ranked.add(new Ranked(entry, rank, editDistance(candidate, name)));
        }
        ranked.sort((a, b) -> {
            if (a.rank() != b.rank()) return Integer.compare(a.rank(), b.rank());
            if (a.distance() != b.distance()) return Integer.compare(a.distance(), b.distance());
            return a.entry().compareTo(b.entry());
        });
        List<String> out = new ArrayList<>();
        for (Ranked match : ranked.subList(0, Math.min(3, ranked.size()))) out.add(match.entry());
        return out;
    }

    private record Ranked(String entry, int rank, int distance) {}

    private static Integer tier(String candidate, String name, String wanted, int typos) {
        if (candidate.equals(name)) return 1;
        // Names that only differ in look-alike characters are what alternatePath recovers or deliberately skips.
        if (canonical(candidate).equals(canonical(name))) return null;
        String found = stem(candidate);
        if (found.equals(wanted)) return 2;
        if (Math.min(found.length(), wanted.length()) >= 3
                && (candidate.contains(name) || name.contains(candidate) || found.contains(wanted) || wanted.contains(found))) {
            return 3;
        }
        // Folders can be huge, so skip the distance when the lengths alone rule out a typo.
        if (typos > 0 && Math.abs(found.length() - wanted.length()) <= typos && editDistance(found, wanted) <= typos) {
            return 4;
        }
        return null;
    }

    static String canonical(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC)
                .replace(' ', ' ')
                .replace(' ', ' ')
                .replace('‘', '\'')
                .replace('’', '\'');
    }

    private static String stem(String name) {
        String ext = extname(name);
        String stem = name.substring(0, name.length() - ext.length());
        return stem.isEmpty() ? name : stem;
    }

    /** Node {@code path.extname} on the base name. */
    private static String extname(String name) {
        String base = basename(name);
        if (base.equals("..")) return "";
        int dot = base.lastIndexOf('.');
        return dot <= 0 ? "" : base.substring(dot);
    }

    private static int editDistance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] current = new int[b.length() + 1];
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                current[j] = Math.min(Math.min(previous[j] + 1, current[j - 1] + 1),
                        previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            previous = current;
        }
        return previous[b.length()];
    }

    // ---- POSIX path rules and helpers ------------------------------------------------------------------------------

    /** Node {@code path.dirname} on POSIX paths. */
    static String dirname(String path) {
        String trimmed = path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        int slash = trimmed.lastIndexOf('/');
        if (slash < 0) return ".";
        if (slash == 0) return "/";
        return trimmed.substring(0, slash);
    }

    private static String basename(String path) {
        String trimmed = path;
        while (trimmed.length() > 1 && trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed.substring(trimmed.lastIndexOf('/') + 1);
    }

    /** Node {@code path.join}: joins and normalizes. */
    private static String joinPath(String base, String child) {
        return Paths.get(base).resolve(child).normalize().toString();
    }

    private static String relative(String from, String to) {
        return Paths.get(from).relativize(Paths.get(to)).toString();
    }

    /** Stand-in for {@code FSUtil.contains(parent, child)}: child is parent or inside it. */
    private static boolean contains(String parent, String child) {
        String rel = relative(parent, child);
        return !rel.equals("..") && !rel.startsWith("../") && !rel.startsWith("/");
    }

    private static Map<String, Object> orderedMap(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }
}
