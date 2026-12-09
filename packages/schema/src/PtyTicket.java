package opencode.schema;

import static opencode.schema.Schema.PositiveInt;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as PtyTicket from "./pty-ticket.js"}. */
public final class PtyTicket {
    private PtyTicket() {}

    public record ConnectToken(String ticket, Number expires_in) implements Schema.Codec {}

    public static final Schema<Rec> ConnectToken = Schema.struct(
        "ticket", Schema.string(),
        "expires_in", PositiveInt).annotate("identifier", "PtyTicket.ConnectToken");
}
