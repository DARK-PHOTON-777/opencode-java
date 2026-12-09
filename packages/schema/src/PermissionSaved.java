package opencode.schema;

import static opencode.schema.Schema.DateTimeUtcFromMillis;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as PermissionSaved from "./permission-saved.js"}. Statics: {@code ID.create()} -> {@link #ID_create()}. */
public final class PermissionSaved {
    private PermissionSaved() {}

    public static final Schema<String> ID = Schema.string()
        .branded("PermissionSaved.ID")
        .annotate("identifier", "PermissionSaved.ID");

    public static String ID_create() {
        return Schema.decodeUnknownSync(ID, "psv_" + Identifier.ascending());
    }

    public record Time(Object created, Object updated) {}

    public record Info(String id, String projectID, String action, String resource, Time time) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "projectID", ProjectId.ProjectID,
            "action", Schema.string(),
            "resource", Schema.string(),
            "time", Schema.struct(
                "created", DateTimeUtcFromMillis,
                "updated", DateTimeUtcFromMillis))
        .annotate("identifier", "PermissionSaved.Info");
}
