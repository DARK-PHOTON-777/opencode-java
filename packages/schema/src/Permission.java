package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Permission from "./permission.js"}. Statics: {@code ID.create(id?)} -> {@link #ID_create(String)}. */
public final class Permission {
    private Permission() {}

    public static final Schema<String> ID = Schema.string()
        .check(Schema.isStartingWith("per"))
        .branded("Permission.ID")
        .annotate("identifier", "Permission.ID");

    public static String ID_create() {
        return ID_create(null);
    }

    public static String ID_create(String id) {
        return Schema.decodeUnknownSync(ID, id != null ? id : "per_" + Identifier.ascending());
    }

    public static final Schema<Object> Source = Schema.<Object>union(Schema.struct(
            "type", Schema.literal("tool"),
            "messageID", Schema.string(),
            "id", Schema.string()))
        .annotate("identifier", "Permission.Source");

    public static final Schema<Rec> Request = Schema.struct(Schema.fieldsOf(Schema.fields("id", ID),
            "sessionID", SessionId.SessionID,
            "action", Schema.string(),
            "resources", Schema.array(Schema.string()),
            "save", optional(Schema.array(Schema.string())),
            "metadata", optional(Schema.record(Schema.string(), Schema.unknown())),
            "source", optional(Source),
            "message", optional(Schema.string())))
        .annotate("identifier", "Permission.Request");

    /** {@code Request}: save/metadata/source/message may be null. */
    public record Request(String id, String sessionID, String action, List<String> resources, List<String> save,
        Map<String, Object> metadata, Rec source, String message) implements Schema.Codec {}

    public static final Schema<Object> Reply = Schema.literals("once", "always", "reject")
        .annotate("identifier", "Permission.Reply");

    private static final opencode.schema.Event.Definition Asked = ephemeral("permission.asked", Request.fields());
    private static final opencode.schema.Event.Definition Replied = ephemeral("permission.replied", Schema.fields(
        "sessionID", SessionId.SessionID,
        "requestID", ID,
        "reply", Reply));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Asked = Permission.Asked;
        public static final opencode.schema.Event.Definition Replied = Permission.Replied;
        public static final List<opencode.schema.Event.Definition> Definitions =
            inventory(Permission.Asked, Permission.Replied);
    }

    public static final Schema<Object> Effect = Schema.literals("allow", "deny", "ask")
        .annotate("identifier", "Permission.Effect");

    public record Rule(String action, String resource, String effect) implements Schema.Codec {}

    public static final Schema<Rec> Rule = Schema.struct(
            "action", Schema.string(),
            "resource", Schema.string(),
            "effect", Effect)
        .annotate("identifier", "Permission.Rule");

    public static final Schema<List<Rec>> Ruleset = Schema.array(Rule).annotate("identifier", "Permission.Ruleset");
}
