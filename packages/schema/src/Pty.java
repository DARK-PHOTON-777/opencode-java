package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.PositiveInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Pty from "./pty.js"}.
 * Statics: {@code ID.create()} -> {@link #ID_create()}, {@code ID.ascending(id?)} -> {@link #ID_ascending(String)}.
 */
public final class Pty {
    private Pty() {}

    private static final Schema<String> IDSchema = Schema.string()
        .check(Schema.isStartingWith("pty"))
        .branded("PtyID")
        .annotate("identifier", "Pty.ID");

    public static final Schema<String> ID = IDSchema;

    public static String ID_create() {
        return Schema.decodeUnknownSync(IDSchema, "pty_" + Identifier.ascending());
    }

    public static String ID_ascending() {
        return ID_create();
    }

    public static String ID_ascending(String id) {
        return id == null ? ID_create() : Schema.decodeUnknownSync(IDSchema, id);
    }

    public record Info(String id, String title, String command, List<String> args, String cwd, String status,
        Number pid, Number exitCode) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "title", Schema.string(),
            "command", Schema.string(),
            "args", Schema.array(Schema.string()),
            "cwd", Schema.string(),
            "status", Schema.literals("running", "exited"),
            "pid", NonNegativeInt,
            "exitCode", optional(NonNegativeInt))
        .annotate("identifier", "Pty");

    private static final opencode.schema.Event.Definition Created = ephemeral("pty.created", Schema.fields("info", Info));
    private static final opencode.schema.Event.Definition Updated = ephemeral("pty.updated", Schema.fields("info", Info));
    private static final opencode.schema.Event.Definition Exited =
        ephemeral("pty.exited", Schema.fields("id", ID, "exitCode", NonNegativeInt));
    private static final opencode.schema.Event.Definition Deleted = ephemeral("pty.deleted", Schema.fields("id", ID));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Created = Pty.Created;
        public static final opencode.schema.Event.Definition Updated = Pty.Updated;
        public static final opencode.schema.Event.Definition Exited = Pty.Exited;
        public static final opencode.schema.Event.Definition Deleted = Pty.Deleted;
        public static final List<opencode.schema.Event.Definition> Definitions =
            inventory(Pty.Created, Pty.Updated, Pty.Exited, Pty.Deleted);
    }

    public record CreateInput(String command, List<String> args, String cwd, String title, Map<String, String> env)
        implements Schema.Codec {}

    public static final Schema<Rec> CreateInput = Schema.struct(
        "command", optional(Schema.string()),
        "args", optional(Schema.array(Schema.string())),
        "cwd", optional(Schema.string()),
        "title", optional(Schema.string()),
        "env", optional(Schema.record(Schema.string(), Schema.string())));

    public record Size(Number rows, Number cols) implements Schema.Codec {}

    public record UpdateInput(String title, Size size) implements Schema.Codec {}

    public static final Schema<Rec> UpdateInput = Schema.struct(
        "title", optional(Schema.string()),
        "size", optional(Schema.struct(
            "rows", PositiveInt,
            "cols", PositiveInt)));
}
