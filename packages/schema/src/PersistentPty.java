package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/**
 * Upstream {@code export * as PersistentPty from "./persistent-pty.js"}. Types are the decoded {@link Rec} of the
 * same-named schema. {@code Schema.Uint8Array} (checkpoint) is a {@code byte[]}.
 */
public final class PersistentPty {
    private PersistentPty() {}

    private static final Schema<Number> NonNegativeInt = opencode.schema.Schema.NonNegativeInt;
    private static final Schema<Number> PositiveInt = opencode.schema.Schema.PositiveInt;

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    private static Schema<Rec> size() {
        return Schema.struct("cols", PositiveInt, "rows", PositiveInt);
    }

    public static final Schema<Rec> Info = Schema.struct(
            Schema.fieldsOf(
                Pty.Info.fields(),
                "sessionID", Session.ID,
                "userTitle", Schema.nullOr(Schema.string()),
                "foregroundProcess", Schema.nullOr(Schema.string()),
                "size", size(),
                "output", Schema.struct("head", NonNegativeInt, "tail", NonNegativeInt)))
        .annotate("identifier", "PersistentPty.Info");

    public static final Schema<Rec> Handoff = Schema.struct(
            "directory", Schema.string(),
            "instanceID", Schema.string(),
            "ticket", Schema.string(),
            "expiresAt", Schema.number())
        .annotate("identifier", "PersistentPty.Handoff");

    public static final Schema<Rec> CreateInput = Schema.struct(
            "command", optional(Schema.string()),
            "args", Schema.array(Schema.string()),
            "cwd", optional(Schema.string()),
            "title", Schema.string(),
            "env", Schema.record(Schema.string(), Schema.string()),
            "size", optional(size()))
        .annotate("identifier", "PersistentPty.CreateInput");

    public static final Schema<Rec> UpdateInput = Schema.struct(
            "attachmentID", optional(Schema.string()),
            "size", optional(size()),
            "title", optional(Schema.nullOr(Schema.string())))
        .annotate("identifier", "PersistentPty.UpdateInput");

    /** {@code Schema.Uint8Array}: a {@code byte[]} in Java. */
    private static final Schema<Object> Uint8Array = Schema.<Object>declare(v -> v instanceof byte[], "Uint8Array");

    public static final Schema<Rec> Snapshot = Schema.struct(
            "info", Info,
            "text", Schema.string(),
            "checkpoint", Uint8Array,
            "cursor", Schema.struct("x", NonNegativeInt, "y", NonNegativeInt))
        .annotate("identifier", "PersistentPty.Snapshot");

    public static final Schema<Number> ReadLines = PositiveInt
        .check(Schema.isLessThanOrEqualTo(65535))
        .annotate("identifier", "PersistentPty.ReadLines");

    public static final Schema<Rec> ReadResult = Schema.struct(
            "ptyID", Pty.ID,
            "title", Schema.string(),
            "cwd", Schema.string(),
            "foregroundProcess", Schema.nullOr(Schema.string()),
            "screen", Schema.struct(
                "text", Schema.string(),
                "cols", PositiveInt,
                "rows", PositiveInt,
                "cursor", Snapshot.fields().get("cursor")))
        .annotate("identifier", "PersistentPty.ReadResult");

    /** {@code PersistentPty.Event}: {@code { Added, Removed, Updated, Definitions }}. */
    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Added = opencode.schema.Event.ephemeral(
            "persistent-pty.added", Schema.fields("sessionID", Session.ID, "terminal", Info));
        public static final opencode.schema.Event.Definition Removed = opencode.schema.Event.ephemeral(
            "persistent-pty.removed", Schema.fields("sessionID", Session.ID, "ptyID", Pty.ID));
        public static final opencode.schema.Event.Definition Updated = opencode.schema.Event.ephemeral(
            "persistent-pty.updated", Schema.fields("sessionID", Session.ID, "terminal", Info));
        public static final java.util.List<opencode.schema.Event.Definition> Definitions = opencode.schema.Event.inventory(Added, Removed, Updated);
    }
}
