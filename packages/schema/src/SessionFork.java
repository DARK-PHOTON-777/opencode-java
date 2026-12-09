package opencode.schema;

import effect4j.Schema;

/** Upstream {@code export * as SessionFork from "./session-fork.js"}. */
public final class SessionFork {
    private SessionFork() {}

    public static final Schema<Object> Boundary = Schema.<Object>union(
            Schema.struct("type", Schema.literal("before"), "messageID", SessionMessage.ID),
            Schema.struct("type", Schema.literal("through"), "messageID", SessionMessage.ID))
        .annotate("identifier", "Session.ForkBoundary");
}
