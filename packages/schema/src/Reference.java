package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Reference from "./reference.js"}. */
public final class Reference {
    private Reference() {}

    private static final opencode.schema.Event.Definition Updated = ephemeral("reference.updated", Map.of());

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Reference.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Reference.Updated);
    }

    public record LocalSource(String type, String path, String description, Boolean hidden) implements Schema.Codec {}

    public static final Schema<Rec> LocalSource = Schema.struct(
            "type", Schema.literal("local"),
            "path", AbsolutePath,
            "description", optional(Schema.string()),
            "hidden", optional(Schema.bool()))
        .annotate("identifier", "Reference.LocalSource");

    public record GitSource(String type, String repository, String branch, String description, Boolean hidden)
        implements Schema.Codec {}

    public static final Schema<Rec> GitSource = Schema.struct(
            "type", Schema.literal("git"),
            "repository", Schema.string(),
            "branch", optional(Schema.string()),
            "description", optional(Schema.string()),
            "hidden", optional(Schema.bool()))
        .annotate("identifier", "Reference.GitSource");

    public static final Schema<Object> Source = Schema.<Object>union(LocalSource, GitSource)
        .pipe(Schema.toTaggedUnion("type"))
        .annotate("identifier", "Reference.Source");

    /** {@code Info}: description/hidden may be null; source is a decoded {@link #Source} Rec. */
    public record Info(String name, String path, String description, Boolean hidden, Rec source)
        implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "name", Schema.string(),
            "path", AbsolutePath,
            "description", optional(Schema.string()),
            "hidden", optional(Schema.bool()),
            "source", Source)
        .annotate("identifier", "Reference.Info");
}
