package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as WorkspaceEvent from "./workspace-event.js"}. */
public final class WorkspaceEvent {
    private WorkspaceEvent() {}

    public record ConnectionStatus(String workspaceID, String status) implements Schema.Codec {}

    public static final Schema<Rec> ConnectionStatus = Schema.struct(
            "workspaceID", WorkspaceId.WorkspaceID,
            "status", Schema.literals("connected", "connecting", "disconnected", "error"))
        .annotate("identifier", "WorkspaceEvent.ConnectionStatus");

    public static final Event.Definition Ready = Event.ephemeral("workspace.ready", Schema.fields(
        "name", Schema.string()));

    public static final Event.Definition Failed = Event.ephemeral("workspace.failed", Schema.fields(
        "message", Schema.string()));

    public static final Event.Definition Status = Event.ephemeral("workspace.status", ConnectionStatus.fields());

    public static final List<Event.Definition> Definitions = Event.inventory(Ready, Failed, Status);
}
