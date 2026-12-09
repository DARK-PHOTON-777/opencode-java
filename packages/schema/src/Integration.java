package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Integration from "./integration.js"}.
 * Statics: {@code AttemptID.create()} -> {@link #AttemptID_create()}.
 * {@code Event = { Updated, Definitions }} -> {@link #Event_Updated} / {@link #Event_Definitions}.
 */
public final class Integration {
    private Integration() {}

    public static final Schema<String> ID = IntegrationId.IntegrationID;
    public static final Schema<String> MethodID = IntegrationId.IntegrationMethodID;

    public static final Schema<Rec> OAuthMethod = Schema.struct(
            "id", MethodID,
            "type", Schema.literal("oauth"),
            "label", Schema.string(),
            "form", opencode.schema.Schema.optional(Form.Fields))
        .annotate("identifier", "Integration.OAuthMethod");

    public static final Schema<Rec> CommandMethod = Schema.struct(
            "id", MethodID,
            "type", Schema.literal("command"),
            "label", Schema.string(),
            "command", Schema.array(Schema.string()))
        .annotate("identifier", "Integration.CommandMethod");

    public static final Schema<Rec> KeyMethod = Schema.struct(
            "type", Schema.literal("key"),
            "label", opencode.schema.Schema.optional(Schema.string()),
            "form", opencode.schema.Schema.optional(Form.Fields))
        .annotate("identifier", "Integration.KeyMethod");

    /** Saves a reference to credentials managed outside opencode, configured by the form answers. */
    public static final Schema<Rec> ExternalMethod = Schema.struct(
            "id", MethodID,
            "type", Schema.literal("external"),
            "label", Schema.string(),
            "form", opencode.schema.Schema.optional(Form.Fields))
        .annotate("identifier", "Integration.ExternalMethod");

    public static final Schema<Rec> EnvMethod = Schema.struct(
            "type", Schema.literal("env"),
            "names", Schema.array(Schema.string()))
        .annotate("identifier", "Integration.EnvMethod");

    public static final Schema<Object> Method = Schema.<Object>union(OAuthMethod, CommandMethod, KeyMethod, ExternalMethod, EnvMethod)
        .pipe(Schema.<Object>toTaggedUnion("type"))
        .annotate("identifier", "Integration.Method");

    private static final Event.Definition Updated = Event.ephemeral("integration.updated", Map.of());
    public static final Event.Definition Event_Updated = Updated;
    public static final List<Event.Definition> Event_Definitions = Event.inventory(Updated);

    public static final Schema<Rec> Ref = Schema.struct(
            "id", ID,
            "name", Schema.string(),
            "metadata", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.any())))
        .annotate("identifier", "Integration.Ref");

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "name", Schema.string(),
            "metadata", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.any())),
            "methods", Schema.array(Method),
            "connections", Schema.array(Connection.Info))
        .annotate("identifier", "Integration.Info");

    public static final Schema<String> AttemptID = Schema.string()
        .branded("Integration.AttemptID")
        .annotate("identifier", "Integration.AttemptID");

    /** Upstream statics {@code AttemptID.create}. */
    public static String AttemptID_create() {
        return "con_" + Identifier.ascending();
    }

    private static final Schema<Rec> AttemptTime = Schema.struct(
        "created", Schema.number(),
        "expires", Schema.number());

    /** Upstream {@code class Attempt extends Schema.Class<Attempt>("Integration.Attempt")}. */
    public static final Schema<Rec> Attempt = Schema.clazz("Integration.Attempt", Schema.fields(
        "attemptID", AttemptID,
        "url", Schema.string(),
        "instructions", Schema.string(),
        "mode", Schema.literals("auto", "code"),
        // An `auto` attempt also accepts the redirect URL pasted from the browser as its `code`.
        "paste", Schema.optionalKey(Schema.literal(true)),
        "time", AttemptTime));

    public static final Schema<Object> AttemptStatus = Schema.<Object>union(
            Schema.struct("status", Schema.literal("pending"), "time", AttemptTime),
            Schema.struct("status", Schema.literal("complete"), "time", AttemptTime),
            Schema.struct("status", Schema.literal("failed"), "message", Schema.string(), "time", AttemptTime),
            Schema.struct("status", Schema.literal("expired"), "time", AttemptTime))
        .pipe(Schema.<Object>toTaggedUnion("status"))
        .annotate("identifier", "Integration.AttemptStatus");

    public static final Schema<Rec> CommandAttempt = Schema.struct(
            "attemptID", AttemptID,
            "time", AttemptTime)
        .annotate("identifier", "Integration.CommandAttempt");

    public static final Schema<Object> CommandAttemptStatus = Schema.<Object>union(
            Schema.struct("status", Schema.literal("pending"), "message", opencode.schema.Schema.optional(Schema.string()), "time", AttemptTime),
            Schema.struct("status", Schema.literal("complete"), "time", AttemptTime),
            Schema.struct("status", Schema.literal("failed"), "message", Schema.string(), "time", AttemptTime),
            Schema.struct("status", Schema.literal("expired"), "time", AttemptTime))
        .pipe(Schema.<Object>toTaggedUnion("status"))
        .annotate("identifier", "Integration.CommandAttemptStatus");
}
