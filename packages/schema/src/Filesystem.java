package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.PositiveInt;
import static opencode.schema.Schema.RelativePath;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as FileSystem from "./filesystem.js"}. */
public final class Filesystem {
    private Filesystem() {}

    private static final opencode.schema.Event.Definition Changed = ephemeral("filesystem.changed", Schema.fields(
        "file", Schema.string(),
        "event", Schema.literals("add", "change", "unlink")));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Changed = Filesystem.Changed;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Filesystem.Changed);
    }

    public record Entry(String path, String type) implements Schema.Codec {}

    public static final Schema<Rec> Entry = Schema.struct(
            "path", RelativePath,
            "type", Schema.literals("file", "directory"))
        .annotate("identifier", "FileSystem.Entry");

    public record Submatch(String text, Number start, Number end) implements Schema.Codec {}

    public static final Schema<Rec> Submatch = Schema.struct(
            "text", Schema.string(),
            "start", NonNegativeInt,
            "end", NonNegativeInt)
        .annotate("identifier", "FileSystem.Submatch");

    public record Match(Entry entry, Number line, Number offset, String text, List<Submatch> submatches)
        implements Schema.Codec {}

    public static final Schema<Rec> Match = Schema.struct(
            "entry", Entry,
            "line", PositiveInt,
            "offset", NonNegativeInt,
            "text", Schema.string(),
            "submatches", Schema.array(Submatch))
        .annotate("identifier", "FileSystem.Match");

    /** {@code FindInput}: type and limit may be null. */
    public record FindInput(String query, String type, Number limit) implements Schema.Codec {}

    public static final Schema<Rec> FindInput = Schema.clazz("FileSystem.FindInput", Schema.fields(
        "query", Schema.string(),
        "type", optional(Schema.literals("file", "directory")),
        "limit", optional(PositiveInt)));

    public record Write(String path) implements Schema.Codec {}

    public static final Schema<Rec> Write = Schema.struct("path", AbsolutePath)
        .annotate("identifier", "FileSystem.Write");
}
