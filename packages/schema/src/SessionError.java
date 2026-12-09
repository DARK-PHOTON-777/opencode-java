package opencode.schema;

import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as SessionError from "./session-error.ts"}. */
public final class SessionError {
    private SessionError() {}

    /** Upstream {@code Error} (interface and schema). */
    public record Error(String type, String message, Number status, Rec response, Number retryAfterMs)
        implements Schema.Codec {}

    public static final Schema<Rec> Error = Schema.struct(
        "type", Schema.string(),
        "message", Schema.string(),
        "status", optional(Schema.integer().check(Schema.isBetween(100, 599))),
        "response", optional(Schema.struct("body", Schema.string())),
        // How long the provider asked to wait before trying again, counted from when the failure was recorded.
        "retryAfterMs", optional(NonNegativeInt)).annotate("identifier", "Session.StructuredError");
}
