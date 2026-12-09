package opencode.schema;

import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as Location from "./location.js"}. */
public final class Location {
    private Location() {}

    /** {@code Ref}: workspaceID may be null. */
    public record Ref(String directory, String workspaceID) implements Schema.Codec {}

    public static final Schema<Rec> Ref = Schema.struct(
            "directory", AbsolutePath,
            "workspaceID", optional(WorkspaceId.WorkspaceID))
        .annotate("identifier", "Location.Ref");

    public record PublicRef(String directory) implements Schema.Codec {}

    public static final Schema<Rec> PublicRef = Ref.omit("workspaceID").annotate("identifier", "Location.PublicRef");

    public record Project(String id, String directory, String canonical) implements Schema.Codec {}

    public record Info(String directory, String workspaceID, Project project) implements Schema.Codec {}

    /** {@code Location.Info} class schema. */
    public static final Schema<Rec> Info = Schema.clazz("Location.Info", Schema.fields(
        "directory", AbsolutePath,
        "workspaceID", optional(WorkspaceId.WorkspaceID),
        "project", Schema.struct(
            "id", ProjectId.ProjectID,
            "directory", AbsolutePath,
            "canonical", AbsolutePath)));

    public static final Schema<Rec> PublicInfo = Info.omit("workspaceID").annotate("identifier", "Location.PublicInfo");

    public record PublicInfo(String directory, Project project) implements Schema.Codec {}

    public static Schema<Rec> response(Schema<?> data) {
        return Schema.struct("location", PublicRef, "data", data);
    }
}
