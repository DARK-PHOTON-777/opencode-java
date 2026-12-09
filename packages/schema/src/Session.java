package opencode.schema;

import effect4j.DateTime;
import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Upstream {@code export * as Session from "./session.js"}. Types ({@code ID}, {@code Metadata}, {@code Info},
 * {@code ListAnchor}, {@code ListFilter}, {@code ListCursor}, {@code ForkBoundary}) are the decoded values of the
 * same-named schemas ({@link Rec}, or {@code String} for the branded ones). {@code ListCursor.make} / {@code .parse}
 * (attached upstream with {@code statics}) are {@link #ListCursor_make} / {@link #ListCursor_parse}.
 */
public final class Session {
    private Session() {}

    private static final Schema<DateTime> DateTimeUtcFromMillis = opencode.schema.Schema.DateTimeUtcFromMillis;

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    public static final Schema<String> ID = SessionId.SessionID;

    public static final Schema<Rec> Metadata = SessionMetadata.SessionMetadata;

    /** {@code Session.Event = SessionEvent}. */
    public static final Class<SessionEvent> Event = SessionEvent.class;

    /** {@code export { Revert }}. */
    public static final Schema<Rec> Revert = SessionRevert.Revert;

    public static final Schema<Object> ForkBoundary = SessionFork.Boundary;

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "parentID", optional(ID),
            "fork", optional(Schema.struct("sessionID", ID, "boundary", ForkBoundary)),
            "projectID", Project.ID,
            "agent", optional(Agent.ID),
            "model", optional(Model.Ref),
            "cost", Money.USD,
            "tokens", TokenUsage.Info,
            /** Outcome of the last completed execution, recorded at {@code time.idle}. Absent until a run reaches a terminal transition. */
            "outcome", optional(Schema.literals("succeeded", "failed", "interrupted")),
            "time", Schema.struct(
                "created", DateTimeUtcFromMillis,
                "updated", DateTimeUtcFromMillis,
                /** Start of the most recent execution. While it runs, {@code idle} still holds the previous execution's end. Resuming after a restart starts a new execution. */
                "busy", optional(DateTimeUtcFromMillis),
                /** End of the most recent completed execution. */
                "idle", optional(DateTimeUtcFromMillis),
                "viewed", optional(DateTimeUtcFromMillis),
                "archived", optional(DateTimeUtcFromMillis)),
            "title", optional(Schema.string()),
            "location", Location.Ref,
            "subpath", optional(opencode.schema.Schema.RelativePath),
            "metadata", optional(Metadata),
            /** Evaluated after the agent's rules; the last matching rule wins. */
            "permissions", optional(Permission.Ruleset),
            "revert", optional(Revert))
        .annotate("identifier", "Session.Info");

    public static final Schema<Rec> ListAnchor = Schema.struct(
            "id", ID,
            "time", Schema.finite(),
            "direction", Schema.literals("previous", "next"))
        .annotate("identifier", "Session.ListAnchor");

    // These fields are also the session.list HTTP query parameters. Raw Schema.optional keeps that
    // endpoint's OpenAPI parameters unchanged.
    private static java.util.Map<String, Schema<?>> listFilterFields() {
        return Schema.fields(
            "order", Schema.optional(Schema.literals("asc", "desc")).annotate("description",
                "Session order for the first page. Use desc for newest first or asc for oldest first."),
            "search", Schema.optional(Schema.string()),
            "parentID", Schema.optional(Schema.<Object>union(
                    ID,
                    Schema.<Object>literal("null").transform(Schema.nul(), v -> null, v -> "null"))
                .annotate("description", "Filter by parent session. Use null to return only root sessions.")),
            "archived", Schema.optional(Schema.<Object>literals("true", "false")
                .pipe(Schema.<Object, Boolean, Boolean>decodeTo(
                    Schema.bool(),
                    value -> "true".equals(value),
                    value -> value))
                .annotate("description",
                    "Filter by archive state. Use true to return only archived sessions or false to exclude them. Omit to include both.")));
    }

    private static final java.util.Map<String, Schema<?>> ListFilterFields = listFilterFields();

    public static final Schema<Rec> ListFilter = Schema.struct(Schema.fieldsOf(
            ListFilterFields,
            "directory", Schema.optional(opencode.schema.Schema.AbsolutePath),
            "project", Schema.optional(Project.ID),
            "subpath", Schema.optional(opencode.schema.Schema.RelativePath)))
        .annotate("identifier", "Session.ListFilter");

    private static final Schema<Object> ListCursorInput = Schema.<Object>union(
        Schema.struct(Schema.fieldsOf(ListFilterFields,
            "directory", opencode.schema.Schema.AbsolutePath, "anchor", ListAnchor)),
        Schema.struct(Schema.fieldsOf(ListFilterFields,
            "project", Project.ID, "subpath", Schema.optional(opencode.schema.Schema.RelativePath), "anchor", ListAnchor)),
        Schema.struct(Schema.fieldsOf(ListFilterFields, "anchor", ListAnchor)));

    private static final Schema<Object> ListCursorJson = Schema.fromJsonString(ListCursorInput);

    public static final Schema<String> ListCursor = Schema.<String>string()
        .branded("SessionsCursor")
        .annotate(java.util.Map.of(
            "identifier", "SessionsCursor",
            "description", "Opaque pagination cursor returned as cursor.previous or cursor.next in the previous response."));

    /** {@code ListCursor.make}: encodes the input as JSON, then Base64Url. */
    public static String ListCursor_make(Object input) {
        String json = (String) Schema.encodeSync(ListCursorJson, input);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    /** {@code ListCursor.parse}: fails with {@code "Invalid cursor"}. */
    public static Effect<Object, String> ListCursor_parse(String input) {
        return Effect.<Object, String>suspend(() -> {
            String decoded;
            try {
                decoded = new String(Base64.getUrlDecoder().decode(input), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return Effect.<Object, String>fail("Invalid cursor");
            }
            return Schema.decodeUnknownEffect(ListCursorJson, decoded)
                .<String>catchAll(e -> Effect.<Object, String>fail("Invalid cursor"));
        });
    }
}
