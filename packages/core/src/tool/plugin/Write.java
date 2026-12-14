package opencode.core.tool.plugin;

import effect4j.Effect;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Tool;
import opencode.core.Flag;
import opencode.core.FileAccess;
import opencode.core.FileWrite;
import opencode.core.plugin.Context;
import opencode.core.tool.Runtime;

/**
 * Port of core/src/tool/plugin/write.ts (namespace {@code WriteTool}). Model-facing file-write leaf. Relative paths
 * resolve within the active Location. Absolute paths inside that Location are accepted, while explicit absolute
 * external paths retain mutation capability through a separate external_directory approval before edit approval.
 *
 * <p>Upstream {@code Plugin} is {@link #plugin}. The tool's {@code execute} returns the output string here; upstream's
 * {@code { output }} result has no other field for this tool.
 */
public final class Write {
    private Write() {}

    public static final String NAME = "write";

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION = "Writes a file to the local filesystem, overwriting if one exists.\n\n"
            + "Missing parent directories are created automatically.\n\n"
            + "Use this tool to create new files or overwrite existing files. For partial changes, use the edit tool instead.";

    /** The Code Mode description, verbatim from upstream. */
    public static final String CODEMODE_DESCRIPTION = "Create a new file or overwrite an existing file on the local "
            + "filesystem, creating missing parent directories automatically. Prefer `edit` for partial changes to "
            + "existing files.";

    /** Upstream {@code Input} as a JSON Schema (the Java port has no Effect-to-JSON-Schema generator). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "path", Map.of("type", "string", "description", "Path to the file to write to"),
                    "content", Map.of("type", "string", "description", "Content to write to the file")),
            "required", java.util.List.of("path", "content"),
            "additionalProperties", false);

    /** Upstream {@code Output = Schema.String}. */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of("type", "string");

    /** Upstream {@code Input.Type}. */
    public record Input(String path, String content) {
        /** Reads the decoded JSON object a tool call carries. */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Input((String) map.get("path"), (String) map.get("content"));
        }
    }

    /** The result of an execution: the output text (metadata is absent for this tool). */
    public record Result(String output) {}

    /**
     * Upstream {@code execute}: writes through {@code fileWrite}; any failure is wrapped as {@code Unable to write}
     * with the cause kept.
     */
    public static Effect<Result, Object> execute(FileWrite.Service fileWrite, Input input, FileAccess.Invocation context) {
        return fileWrite.write(new FileWrite.WriteInput(input.path(), input.content()), context)
                .map(written -> new Result((written.existed() ? "Wrote" : "Created")
                        + " file successfully: " + written.resource()))
                .mapError(error -> (Object) new Runtime.Failure("Unable to write " + input.path(), error));
    }

    /** The tool as the opencode.ai runtime runs it; {@code invocation} maps a call to its session and call ids. */
    public static Tool tool(FileWrite.Service fileWrite, Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, DESCRIPTION, INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(fileWrite, Input.from(input), invocation.apply(context))
                        .map(result -> (Object) result.output())
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the write tool with the host, with the edit permission and a Code Mode entry
     * when Code Mode is on. Defects are not expected from registration, so they die.
     */
    public static Effect<Void, Object> plugin(Context ctx, FileWrite.Service fileWrite, Flag.Service flags,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return ctx.tool().transform(editor -> editor.add(
                tool(fileWrite, invocation),
                flags.current().full_codemode().enabled()
                        ? new Context.Options(new Context.Codemode(true, CODEMODE_DESCRIPTION), "edit")
                        : new Context.Options(Boolean.FALSE, "edit")))
                .orDie();
    }
}
