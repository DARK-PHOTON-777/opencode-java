package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.Map;

/**
 * Upstream {@code export * as SessionInbox from "./session-inbox.js"}. Note: upstream names {@code Compaction}
 * and {@code Prompt} etc. are schema constants here; sibling classes are referenced fully qualified where shadowed.
 */
public final class SessionInbox {
    private SessionInbox() {}

    public static final Schema<Object> Delivery = Schema.literals("steer", "queue").annotate(Map.of(
        "identifier", "Session.Inbox.Delivery",
        "description",
        "steer delivers before the agent's next model call, even mid-work. queue waits until the agent finishes its current work, then delivers one queued item at a time. Sending defaults to steer."));

    public static final Schema<Rec> UserPayload = Schema.struct(Schema.fieldsOf(
            opencode.schema.Prompt.Prompt.fields(),
            "metadata", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.unknown()))))
        .annotate("identifier", "Session.Inbox.UserPayload");

    /** A {@link #UserPayload} whose files may stay on the server, for clients that opt into {@code experimental-media-uri}. */
    public static final Schema<Rec> MediaUserPayload = Schema.struct(Schema.fieldsOf(
            UserPayload.fields(),
            "files", opencode.schema.Schema.optional(Schema.array(opencode.schema.Prompt.Attachment))))
        .annotate("identifier", "Session.Inbox.MediaUserPayload");

    public static final Schema<Rec> SyntheticPayload = Schema.struct(
            "text", Schema.string(),
            "description", opencode.schema.Schema.optional(Schema.string()),
            "metadata", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.unknown())))
        .annotate("identifier", "Session.Inbox.SyntheticPayload");

    public static final Schema<Rec> CompactionPayload =
        Schema.struct(Map.<String, Schema<?>>of()).annotate("identifier", "Session.Inbox.CompactionPayload");

    public static final Schema<Rec> MovePayload = Schema.struct(
            "location", Location.Ref,
            "projectID", Project.ID,
            "subpath", opencode.schema.Schema.optional(opencode.schema.Schema.RelativePath))
        .annotate("identifier", "Session.Inbox.MovePayload");

    private static final Schema<Rec> UserItem =
        Schema.struct("type", Schema.tag("user"), "payload", UserPayload, "delivery", Delivery);
    private static final Schema<Rec> SyntheticItem =
        Schema.struct("type", Schema.tag("synthetic"), "payload", SyntheticPayload, "delivery", Delivery);
    private static final Schema<Rec> CompactionItem =
        Schema.struct("type", Schema.tag("compaction"), "payload", CompactionPayload, "delivery", Delivery);
    private static final Schema<Rec> MoveItem =
        Schema.struct("type", Schema.tag("move"), "payload", MovePayload, "delivery", Delivery);

    public static final Schema<Object> Item = Schema.<Object>union(UserItem, SyntheticItem, CompactionItem, MoveItem)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Session.Inbox.Item")));

    private static final Map<String, Schema<?>> Enqueued = Schema.fields(
        "id", SessionMessage.ID,
        "sessionID", SessionId.SessionID,
        "time", Schema.struct("created", opencode.schema.Schema.DateTimeUtcFromMillis));

    public static final Schema<Rec> User = Schema.struct(Schema.fieldsOf(Enqueued, flat(UserItem.fields())))
        .annotate("identifier", "Session.Inbox.User");

    /** A {@link #User} whose files may stay on the server, for clients that opt into {@code experimental-media-uri}. */
    public static final Schema<Rec> MediaUser = Schema.struct(Schema.fieldsOf(User.fields(), "payload", MediaUserPayload))
        .annotate("identifier", "Session.Inbox.MediaUser");

    public static final Schema<Rec> Synthetic = Schema.struct(Schema.fieldsOf(Enqueued, flat(SyntheticItem.fields())))
        .annotate("identifier", "Session.Inbox.Synthetic");

    public static final Schema<Rec> Compaction = Schema.struct(Schema.fieldsOf(Enqueued, flat(CompactionItem.fields())))
        .annotate("identifier", "Session.Inbox.Compaction");

    public static final Schema<Rec> Move = Schema.struct(Schema.fieldsOf(Enqueued, flat(MoveItem.fields())))
        .annotate("identifier", "Session.Inbox.Move");

    public static final Schema<Object> Info = Schema.<Object>union(User, Synthetic, Compaction, Move)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Session.Inbox.Info")));

    /** {@link #Info} with {@link #MediaUser} for clients that opt into {@code experimental-media-uri}. */
    public static final Schema<Object> MediaInfo = Schema.<Object>union(MediaUser, Synthetic, Compaction, Move)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Session.Inbox.MediaInfo")));

    /** Flattens an ordered field map into the {@code kv...} varargs of {@link Schema#fieldsOf}. */
    private static Object[] flat(Map<String, Schema<?>> fields) {
        Object[] kv = new Object[fields.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : fields.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }
}
