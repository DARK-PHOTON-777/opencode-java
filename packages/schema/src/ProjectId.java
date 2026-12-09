package opencode.schema;

import effect4j.Schema;

/** Upstream {@code schema/src/project-id.ts} (no namespace export). */
public final class ProjectId {
    private ProjectId() {}

    public static final Schema<String> ProjectID =
        Schema.string().branded("Project.ID").annotate("identifier", "Project.ID");

    /** Upstream static {@code ProjectID.global}. */
    public static final String global = "global";
}
