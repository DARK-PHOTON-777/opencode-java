package opencode.schema;

import effect4j.Schema;

/** Upstream {@code schema/src/workspace-id.ts} (no namespace export). */
public final class WorkspaceId {
    private WorkspaceId() {}

    public static final Schema<String> WorkspaceID = Schema.string()
        .check(Schema.isPattern("^wrk_[A-Za-z0-9_-]+$"))
        .branded("Workspace.ID")
        .annotate("identifier", "Workspace.ID");

    /** Upstream static {@code WorkspaceID.create}. */
    public static String create() {
        return "wrk_" + Identifier.ascending();
    }

    /** Upstream static {@code WorkspaceID.ascending}: the given id when present, else a new one. */
    public static String ascending(String id) {
        if (id == null || id.isEmpty()) return create();
        return id;
    }

    public static String ascending() {
        return create();
    }
}
