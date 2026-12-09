package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as SessionTransfer from "./session-transfer.js"}. */
public final class SessionTransfer {
    private SessionTransfer() {}

    /** {@code SessionTransfer.Data} (also the type of that name). */
    public static final Schema<Rec> Data = Schema.struct(
            "info", Session.Info,
            "messages", Schema.array(SessionMessage.Info))
        .annotate("identifier", "SessionTransfer.Data");
}
