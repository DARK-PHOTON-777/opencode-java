package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Workspace from "./workspace.js"}. */
public final class Workspace {
    private Workspace() {}

    public static final Schema<String> ID = WorkspaceId.WorkspaceID;

    public record DestroyResult(Boolean destroyed) implements Schema.Codec {}

    public static final Schema<Rec> DestroyResult = Schema.struct(
            "destroyed", Schema.bool().annotate("description",
                "True when this request transitioned the workspace from existing to destroyed."))
        .annotate(Map.of(
            "identifier", "WorkspaceDestroyResult",
            "description", "Reports whether this request destroyed an existing workspace."));

    /**
     * Smallest provider-owned JSON value required to reconnect to the same
     * provider resource. Core stores it opaquely and hands it back; only the
     * owning provider reads inside.
     */
    public static final Schema<Rec> Binding = Schema.record(Schema.string(), Schema.json());

    public record Info(String id, String provider, Map<String, Object> binding, Number createdAt, Number lastUsedAt)
        implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Workspace.Info", Schema.fields(
        "id", ID,
        "provider", Schema.string(),
        "binding", Binding,
        "createdAt", Schema.number(),
        "lastUsedAt", Schema.number()));

    /** {@code NotFound}: message is {@code No workspace named <json workspaceID>.}. */
    public static final Schema<TaggedErr> NotFound = Schema.taggedError("Workspace.NotFound",
        Schema.fields("workspaceID", ID),
        rec -> "No workspace named " + jsonString(rec.str("workspaceID")) + ".");

    public static final Schema<TaggedErr> CreateConflict = Schema.taggedError("Workspace.CreateConflict", Schema.fields(
        "workspaceID", ID,
        "provider", Schema.string(),
        "existingProvider", Schema.string()));

    public static final Schema<TaggedErr> ProviderError = Schema.taggedError("WorkspaceDriver.Error", Schema.fields(
        "message", Schema.optional(Schema.string()),
        "cause", Schema.optional(Schema.defect())));

    public static final Schema<TaggedErr> ProviderNotFound = Schema.taggedError("WorkspaceDriver.ProviderNotFound",
        Schema.fields("provider", Schema.string()));

    /** {@code export const Event = WorkspaceEvent}. */
    public static final Class<WorkspaceEvent> Event = WorkspaceEvent.class;
    public static final opencode.schema.Event.Definition Event_Ready = WorkspaceEvent.Ready;
    public static final opencode.schema.Event.Definition Event_Failed = WorkspaceEvent.Failed;
    public static final opencode.schema.Event.Definition Event_Status = WorkspaceEvent.Status;
    public static final List<opencode.schema.Event.Definition> Event_Definitions = WorkspaceEvent.Definitions;

    /** {@code JSON.stringify(string)}. */
    private static String jsonString(String value) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
