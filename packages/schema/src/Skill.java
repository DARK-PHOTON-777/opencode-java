package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Skill from "./skill.js"}. {@code Source.equals} / {@code Source.key} statics ->
 * {@link #Source_equals} / {@link #Source_key} operating on decoded Recs.
 */
public final class Skill {
    private Skill() {}

    public static final Schema<String> ID = Schema.string().branded("Skill.ID").annotate("identifier", "Skill.ID");

    public static final Schema<String> Name = Schema.string().branded("Skill.Name").annotate("identifier", "Skill.Name");

    public record DirectorySource(String type, String path) implements Schema.Codec {}

    public static final Schema<Rec> DirectorySource = Schema.struct(
            "type", Schema.tag("directory"),
            "path", AbsolutePath)
        .annotate("identifier", "Skill.DirectorySource");

    public record UrlSource(String type, String url) implements Schema.Codec {}

    public static final Schema<Rec> UrlSource = Schema.struct(
            "type", Schema.tag("url"),
            "url", Schema.string())
        .annotate("identifier", "Skill.UrlSource");

    /** {@code Info}: description/autoinvoke may be null. */
    public record Info(String id, String name, String description, Boolean autoinvoke, String path, String content)
        implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "name", Name,
            "description", optional(Schema.string()),
            "autoinvoke", optional(Schema.bool()),
            "path", AbsolutePath,
            "content", Schema.string().annotate("description",
                "The SKILL.md body. Empty for a skill whose body loads on demand, such as an MCP skill."))
        .annotate("identifier", "Skill.Info");

    private static final opencode.schema.Event.Definition Updated = ephemeral("skill.updated", Map.of());

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Skill.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Skill.Updated);
    }

    public record EmbeddedSource(String type, Info skill) implements Schema.Codec {}

    public static final Schema<Rec> EmbeddedSource = Schema.struct(
            "type", Schema.tag("embedded"),
            "skill", Schema.<Rec>suspend(() -> Info))
        .annotate("identifier", "Skill.EmbeddedSource");

    /** {@code DirectorySource | UrlSource | EmbeddedSource}: decoded Rec with a {@code type} tag. */
    public static final Schema<Object> Source = Schema.<Object>union(DirectorySource, UrlSource, EmbeddedSource)
        .pipe(Schema.toTaggedUnion("type"))
        .annotate("identifier", "Skill.Source");

    public static boolean Source_equals(Rec a, Rec b) {
        String ta = a.str("type");
        if (!ta.equals(b.str("type"))) return false;
        if (ta.equals("directory")) return a.str("path").equals(b.str("path"));
        if (ta.equals("url")) return a.str("url").equals(b.str("url"));
        if (ta.equals("embedded")) return a.rec("skill").str("id").equals(b.rec("skill").str("id"));
        return false;
    }

    public static String Source_key(Rec source) {
        String type = source.str("type");
        return type.equals("directory")
            ? "directory:" + source.str("path")
            : type.equals("url")
                ? "url:" + source.str("url")
                : "embedded:" + source.rec("skill").str("id");
    }
}
