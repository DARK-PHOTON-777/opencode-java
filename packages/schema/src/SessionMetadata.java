package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/**
 * Host-supplied session annotations, durable and opaque to core. Keys are arbitrary; values must be
 * JSON-serializable. Children and forks inherit the parent's current metadata unless the creator supplies its own.
 * Upstream {@code schema/src/session-metadata.ts} (exports {@code SessionMetadata}).
 */
public final class SessionMetadata {
    private SessionMetadata() {}

    public static final Schema<Rec> SessionMetadata =
        Schema.record(Schema.string(), Schema.json()).annotate("identifier", "Session.Metadata");
}
