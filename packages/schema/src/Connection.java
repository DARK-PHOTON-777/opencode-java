package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as Connection from "./connection.js"}. */
public final class Connection {
    private Connection() {}

    /**
     * Runtime problem an integration reported for a connection. {@code needs_auth} asks the user to sign in again:
     * at {@code url} when set (the credential itself stays valid), otherwise by reconnecting the integration.
     */
    public record Status(String status, String message, String url) implements Schema.Codec {}

    public static final Schema<Rec> Status = Schema.struct(
            "status", Schema.literals("needs_auth"),
            "message", Schema.string(),
            "url", optional(Schema.string()))
        .annotate("identifier", "Connection.Status");

    /** {@code CredentialInfo}: status may be null; method is "key" | "oauth" | "external". */
    public record CredentialInfo(String type, String id, String label, String method, Status status)
        implements Schema.Codec {}

    public static final Schema<Rec> CredentialInfo = Schema.struct(
            "type", Schema.literal("credential"),
            "id", Credential.ID,
            "label", Schema.string(),
            // Whether the connection stores a key, an OAuth grant, or an external credential-source reference.
            "method", Schema.literals("key", "oauth", "external"),
            "status", optional(Status))
        .annotate("identifier", "Connection.CredentialInfo");

    public record EnvInfo(String type, String name, Status status) implements Schema.Codec {}

    public static final Schema<Rec> EnvInfo = Schema.struct(
            "type", Schema.literal("env"),
            "name", Schema.string(),
            "status", optional(Status))
        .annotate("identifier", "Connection.EnvInfo");

    public static final Schema<Object> Info = Schema.<Object>union(CredentialInfo, EnvInfo)
        .pipe(Schema.toTaggedUnion("type"))
        .annotate("identifier", "Connection.Info");
}
