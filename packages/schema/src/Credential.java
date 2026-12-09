package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Credential from "./credential.js"}. Statics: {@code ID.create()} -> {@link #ID_create()}. */
public final class Credential {
    private Credential() {}

    public static final Schema<String> ID = Schema.string()
        .branded("Credential.ID")
        .annotate("identifier", "Credential.ID");

    public static String ID_create() {
        return Schema.decodeUnknownSync(ID, "cred_" + Identifier.ascending());
    }

    // A login was added, renamed or removed. Every change is to exactly one credential.
    private static final opencode.schema.Event.Definition Updated = ephemeral("credential.updated", Schema.fields(
        "integrationID", IntegrationId.IntegrationID,
        "credentialID", ID));
    private static final opencode.schema.Event.Definition Switched = ephemeral("credential.switched", Schema.fields(
        "integrationID", IntegrationId.IntegrationID,
        "credentialID", Schema.nullOr(ID)));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Credential.Updated;
        public static final opencode.schema.Event.Definition Switched = Credential.Switched;
        public static final List<opencode.schema.Event.Definition> Definitions =
            inventory(Credential.Updated, Credential.Switched);
    }

    /** {@code OAuth}: metadata may be null. */
    public record OAuth(String type, String methodID, String refresh, String access, Number expires,
        Map<String, Object> metadata) implements Schema.Codec {}

    public static final Schema<Rec> OAuth = Schema.struct(
            "type", Schema.literal("oauth"),
            "methodID", IntegrationId.IntegrationMethodID,
            "refresh", Schema.string(),
            "access", Schema.string(),
            "expires", NonNegativeInt,
            "metadata", optional(Schema.record(Schema.string(), Schema.unknown())))
        .annotate("identifier", "Credential.OAuth");

    public record Key(String type, String key, Map<String, Object> metadata) implements Schema.Codec {}

    public static final Schema<Rec> Key = Schema.struct(
            "type", Schema.literal("key"),
            "key", Schema.string(),
            "metadata", optional(Schema.record(Schema.string(), Schema.unknown())))
        .annotate("identifier", "Credential.Key");

    /** References a credential source whose secrets and renewal are managed outside the credential store. */
    public record External(String type, String methodID, Map<String, Object> metadata) implements Schema.Codec {}

    public static final Schema<Rec> External = Schema.struct(
            "type", Schema.literal("external"),
            "methodID", IntegrationId.IntegrationMethodID,
            "metadata", optional(Schema.record(Schema.string(), Schema.unknown())))
        .annotate("identifier", "Credential.External");

    public static final Schema<Object> Value = Schema.<Object>union(OAuth, Key, External)
        .pipe(Schema.toTaggedUnion("type"))
        .annotate("identifier", "Credential.Value");

    public record Entry(String id, String integrationID, String label, Boolean active, Rec value)
        implements Schema.Codec {}

    public static final Schema<Rec> Entry = Schema.struct(
            "id", ID,
            "integrationID", IntegrationId.IntegrationID,
            "label", Schema.string(),
            "active", Schema.bool(),
            "value", Value)
        .annotate("identifier", "Credential.Entry");

    /** {@code CreateInput}: id, label, activate may be null. */
    public record CreateInput(String id, String integrationID, String label, Rec value, Boolean activate)
        implements Schema.Codec {}

    public static final Schema<Rec> CreateInput = Schema.struct(
            "id", optional(ID),
            "integrationID", IntegrationId.IntegrationID,
            "label", optional(Schema.string()),
            "value", Value,
            "activate", optional(Schema.bool()))
        .annotate("identifier", "Credential.CreateInput");
}
