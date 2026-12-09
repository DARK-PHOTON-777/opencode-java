package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Shell from "./shell.js"}.
 * Statics: {@code ID.create()} -> {@link #ID_create()}, {@code ID.ascending(id?)} -> {@link #ID_ascending(String)}.
 * Note: {@code annotateKey} (OutputInput) is not in the shim; descriptions are attached with {@code annotate}.
 */
public final class Shell {
    private Shell() {}

    private static final Schema<String> IDSchema = Schema.string()
        .check(Schema.isStartingWith("sh_"))
        .branded("Shell.ID")
        .annotate("identifier", "Shell.ID");

    public static final Schema<String> ID = IDSchema;

    public static String ID_create() {
        return Schema.decodeUnknownSync(IDSchema, "sh_" + Identifier.ascending());
    }

    public static String ID_ascending() {
        return ID_create();
    }

    public static String ID_ascending(String id) {
        return id == null ? ID_create() : Schema.decodeUnknownSync(IDSchema, id);
    }

    public static final Schema<Object> Status = Schema.literals("running", "exited", "timeout", "killed");

    /** {@code Time}: completed may be null. */
    public record Time(Number started, Number completed) implements Schema.Codec {}

    public static final Schema<Rec> Time = Schema.struct(
        "started", Schema.finite().annotate("description", "Start time in milliseconds since the Unix epoch"),
        "completed", optional(Schema.finite()).annotate("description",
            "Completion time in milliseconds since the Unix epoch"));

    // Opaque caller-supplied tags echoed back on Info and events. The Shell service never interprets
    // these; callers (e.g. ShellTool stores the originating session ID) use them to filter or correlate.
    public static final Schema<Rec> Metadata = Schema.record(Schema.string(), Schema.unknown());

    /** {@code Info}: pid, exit, signal may be null. */
    public record Info(String id, String status, String command, String cwd, String shell, String file, Number pid,
        Number exit, String signal, Map<String, Object> metadata, Time time) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "status", Status,
            "command", Schema.string(),
            "cwd", Schema.string(),
            "shell", Schema.string(),
            // Absolute path of the file capturing combined stdout/stderr. Page through it via `output`.
            "file", Schema.string(),
            "pid", optional(NonNegativeInt),
            "exit", optional(Schema.finite()),
            "signal", optional(Schema.string()),
            // Always present; defaults to an empty object when the creator supplies no metadata.
            "metadata", Metadata,
            "time", Time)
        .annotate("identifier", "Shell.Info");

    private static final opencode.schema.Event.Definition Created = ephemeral("shell.created", Schema.fields("info", Info));
    private static final opencode.schema.Event.Definition Exited = ephemeral("shell.exited", Schema.fields(
        "id", ID,
        "exit", optional(Schema.finite()),
        "status", Status));
    private static final opencode.schema.Event.Definition Deleted = ephemeral("shell.deleted", Schema.fields("id", ID));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Created = Shell.Created;
        public static final opencode.schema.Event.Definition Exited = Shell.Exited;
        public static final opencode.schema.Event.Definition Deleted = Shell.Deleted;
        public static final List<opencode.schema.Event.Definition> Definitions =
            inventory(Shell.Created, Shell.Exited, Shell.Deleted);
    }

    public record CreateInput(String command, String cwd, Number timeout, Map<String, Object> metadata)
        implements Schema.Codec {}

    public static final Schema<Rec> CreateInput = Schema.struct(
        "command", Schema.string(),
        "cwd", optional(Schema.string()),
        "timeout", optional(NonNegativeInt),
        "metadata", optional(Metadata));

    public record OutputInput(Number cursor, Number limit) implements Schema.Codec {}

    // Descriptions sit on the inner schema because the query string codec drops annotations on `optional` itself.
    public static final Schema<Rec> OutputInput = Schema.struct(
        "cursor", optional(NonNegativeInt.annotate("description",
            "Byte offset to read from, such as the cursor of the previous page. Defaults to 0.")),
        "limit", optional(NonNegativeInt.annotate("description",
            "Maximum number of bytes to return. Defaults to 65536.")));

    public record Output(String output, Number cursor, Number size, Boolean truncated) implements Schema.Codec {}

    public static final Schema<Rec> Output = Schema.struct(
        "output", Schema.string(),
        // Absolute cursor after this page. Equals `size` once fully caught up.
        "cursor", NonNegativeInt,
        // Total bytes captured so far. A consumer has more to page while `cursor < size`.
        "size", NonNegativeInt,
        "truncated", Schema.bool());
}
