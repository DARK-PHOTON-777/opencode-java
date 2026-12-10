package opencode.core.project;

import effect4j.schema.Rec;
import opencode.schema.Project;

/**
 * Port of project/schema.ts (namespace {@code ProjectSchema}; the file class is named after the file, as the port
 * convention requires). Re-exports the schema package's project types.
 */
public final class Schema {
    private Schema() {}

    public static final effect4j.Schema<String> ID = Project.ID;

    public static final effect4j.Schema<Rec> Current = Project.Current;

    public static final effect4j.Schema<Rec> Info = Project.Info;

    public static final effect4j.Schema<Rec> UpdateInput = Project.UpdateInput;

    // Upstream `Event` is the schema package's Project.Event (event definitions): use opencode.schema.Project.Event.

    /** Upstream {@code Vcs}: VCS kind plus its store path. */
    public static final effect4j.Schema<effect4j.schema.Rec> Vcs = effect4j.Schema.struct(
            "type", Project.Vcs,
            "store", opencode.schema.Schema.AbsolutePath);
}
