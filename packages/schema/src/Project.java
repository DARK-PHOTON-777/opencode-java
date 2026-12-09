package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as Project from "./project.js"}. */
public final class Project {
    private Project() {}

    public static final Schema<String> ID = ProjectId.ProjectID;

    public static final Schema<String> Vcs = Schema.string()
        .check(Schema.isPattern("^[a-z][a-z0-9._-]*$"))
        .annotate("identifier", "Project.Vcs");

    public record Current(String id, String directory, String canonical) implements Schema.Codec {}

    public static final Schema<Rec> Current = Schema.struct(
            "id", ID,
            "directory", AbsolutePath,
            "canonical", AbsolutePath)
        .annotate("identifier", "Project.Current");

    public record Icon(String url, String override, String color) implements Schema.Codec {}

    public static final Schema<Rec> Icon = Schema.struct(
            "url", optional(Schema.string()),
            "override", optional(Schema.string()),
            "color", optional(Schema.string()))
        .annotate("identifier", "Project.Icon");

    public record Commands(String start) implements Schema.Codec {}

    public static final Schema<Rec> Commands = Schema.struct(
            "start", optional(Schema.string().annotate("description",
                "Startup script to run when creating a new workspace (worktree)")))
        .annotate("identifier", "Project.Commands");

    /** {@code Time}: archived may be null. */
    public record Time(Number created, Number updated, Number active, Number archived) implements Schema.Codec {}

    public static final Schema<Rec> Time = Schema.struct(
            "created", NonNegativeInt,
            "updated", NonNegativeInt,
            "active", NonNegativeInt,
            "archived", optional(NonNegativeInt))
        .annotate("identifier", "Project.Time");

    /** {@code Info}: vcs, name, icon, commands may be null. */
    public record Info(String id, String canonical, String vcs, String name, Icon icon, Commands commands, Time time,
        List<String> sandboxes) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "canonical", AbsolutePath,
            "vcs", optional(Vcs),
            "name", optional(Schema.string()),
            "icon", optional(Icon),
            "commands", optional(Commands),
            "time", Time,
            "sandboxes", Schema.array(Schema.string()))
        .annotate("identifier", "Project");

    public record UpdateInput(String projectID, String canonical, String name, Icon icon, Commands commands)
        implements Schema.Codec {}

    public static final Schema<Rec> UpdateInput = Schema.struct(
            "projectID", ID,
            "canonical", optional(AbsolutePath),
            "name", optional(Schema.string()),
            "icon", optional(Icon),
            "commands", optional(Commands))
        .annotate("identifier", "Project.UpdateInput");

    private static final opencode.schema.Event.Definition Updated = ephemeral("project.updated", Info.fields());

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Project.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Project.Updated);
    }
}
