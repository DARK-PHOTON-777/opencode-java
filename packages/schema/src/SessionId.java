package opencode.schema;

import effect4j.Schema;

/** Upstream {@code schema/src/session-id.ts} (no namespace export). */
public final class SessionId {
    private SessionId() {}

    public static final Schema<String> SessionID = Schema.string()
        .check(Schema.isStartingWith("ses"))
        .branded("SessionID")
        .annotate("identifier", "Session.ID");

    /** Upstream static {@code SessionID.create}. */
    public static String create() {
        return "ses_" + Identifier.descending();
    }
}
