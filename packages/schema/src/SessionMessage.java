package opencode.schema;

import effect4j.DateTime;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.Map;

/**
 * Upstream {@code export * as SessionMessage from "./session-message.js"}. Types ({@code ID}, {@code Native},
 * {@code AgentSelected}, ... {@code Info}, {@code Type}, {@code MediaInfo}) are the decoded values of the
 * same-named schemas ({@link Rec}, or {@code String} for the branded {@code ID}). {@code ID.create} /
 * {@code ID.fromEvent} (attached upstream with {@code statics}) are {@link #ID_create} / {@link #ID_fromEvent}.
 */
public final class SessionMessage {
    private SessionMessage() {}

    private static final Schema<Number> PositiveInt = opencode.schema.Schema.PositiveInt;
    private static final Schema<DateTime> DateTimeUtcFromMillis = opencode.schema.Schema.DateTimeUtcFromMillis;
    private static final Schema<String> RelativePath = opencode.schema.Schema.RelativePath;

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    public static final Schema<String> ID = Schema.<String>string()
        .check(Schema.isStartingWith("msg_"))
        .branded("Session.Message.ID")
        .annotate("identifier", "Session.Message.ID");

    public static String ID_create() {
        return "msg_" + Identifier.ascending();
    }

    public static String ID_fromEvent(String eventID) {
        return eventID.replaceFirst("^evt_", "msg_");
    }

    private static final Map<String, Schema<?>> Base = Schema.fields(
        "id", ID,
        "metadata", optional(Schema.record(Schema.string(), Schema.unknown())),
        "time", Schema.struct("created", DateTimeUtcFromMillis));

    /**
     * Provider-owned replay data, keyed by the producing provider's metadata fields and echoed back verbatim. A tool's
     * result data is merged into its call data, so adapters must not reuse a key with a different value across the two.
     */
    public static final Schema<Rec> Native = Schema.record(Schema.string(), Schema.unknown())
        .annotate("identifier", "Session.Message.Native");

    public static final Schema<Rec> AgentSelected = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("agent-switched"),
            "agent", Agent.ID,
            "previous", optional(Agent.ID)))
        .annotate("identifier", "Session.Message.AgentSelected");

    public static final Schema<Rec> ModelSelected = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("model-switched"),
            "model", Model.Ref,
            "previous", optional(Model.Ref)))
        .annotate("identifier", "Session.Message.ModelSelected");

    public static final Schema<Rec> LocationSwitched = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("location-switched"),
            "location", Location.Ref,
            "projectID", optional(Project.ID),
            "subpath", optional(RelativePath),
            "previous", optional(Schema.struct(
                "location", Location.Ref,
                "projectID", optional(Project.ID),
                "subpath", optional(RelativePath)))))
        .annotate("identifier", "Session.Message.LocationSwitched");

    public static final Schema<Rec> User = Schema.struct(Schema.fieldsOf(Base,
            /** Read by the session search index's SQL (`packages/core/src/session/search-index.ts`); a rename needs its `Version` bumped. */
            "text", Prompt.Prompt.fields().get("text"),
            "files", Prompt.Prompt.fields().get("files"),
            "agents", Prompt.Prompt.fields().get("agents"),
            "skills", Prompt.Prompt.fields().get("skills"),
            "type", Schema.<String>tag("user")))
        .annotate("identifier", "Session.Message.User");

    /** A {@link #User} whose files may stay on the server, for clients that opt into {@code experimental-media-uri}. */
    public static final Schema<Rec> MediaUser = Schema.struct(Schema.fieldsOf(User.fields(),
            "files", optional(Schema.array(Prompt.Attachment))))
        .annotate("identifier", "Session.Message.MediaUser");

    public static final Schema<Rec> Synthetic = Schema.struct(Schema.fieldsOf(Base,
            "text", Schema.string(),
            "description", optional(Schema.string()),
            "type", Schema.<String>tag("synthetic")))
        .annotate("identifier", "Session.Message.Synthetic");

    public static final Schema<Rec> System = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("system"),
            /** The model-facing update text, frozen at emit time. */
            "text", Schema.string(),
            /** A short human-readable summary for transcript display. */
            "description", optional(Schema.string())))
        .annotate("identifier", "Session.Message.System");

    public static final Schema<Rec> Skill = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("skill"),
            "skill", opencode.schema.Skill.ID,
            "name", opencode.schema.Skill.Name,
            "text", Schema.string()))
        .annotate("identifier", "Session.Message.Skill");

    public static final Schema<Rec> Shell = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("shell"),
            "shellID", opencode.schema.Shell.ID,
            "command", Schema.string(),
            "status", opencode.schema.Shell.Status,
            "exit", optional(Schema.number()),
            "output", optional(opencode.schema.Shell.Output),
            "time", Schema.struct(
                "created", DateTimeUtcFromMillis,
                "completed", optional(DateTimeUtcFromMillis))))
        .annotate("identifier", "Session.Message.Shell");

    public static final Schema<Rec> ToolStateStreaming = Schema.struct(
            "status", Schema.<String>tag("streaming"),
            "input", Schema.string())
        .annotate("identifier", "Session.Message.ToolState.Streaming");

    public static final Schema<Rec> ToolStateRunning = Schema.struct(
            "status", Schema.<String>tag("running"),
            "input", Schema.record(Schema.string(), Schema.unknown()),
            "metadata", Schema.record(Schema.string(), Schema.json()),
            /** A durable execute's data, saved when its start returned so a restarted server can wait on the call. */
            "data", optional(Schema.json()))
        .annotate("identifier", "Session.Message.ToolState.Running");

    public static final Schema<Rec> ToolStateCompleted = Schema.struct(
            "status", Schema.<String>tag("completed"),
            "input", Schema.record(Schema.string(), Schema.unknown()),
            "content", Schema.nonEmptyArray(Tool.Content),
            "metadata", optional(Schema.record(Schema.string(), Schema.json())))
        .annotate("identifier", "Session.Message.ToolState.Completed");

    public static final Schema<Rec> ToolStateError = Schema.struct(
            "status", Schema.<String>tag("error"),
            "input", Schema.record(Schema.string(), Schema.unknown()),
            "error", SessionError.Error,
            "content", optional(Schema.nonEmptyArray(Tool.Content)),
            "metadata", optional(Schema.record(Schema.string(), Schema.json())))
        .annotate("identifier", "Session.Message.ToolState.Error");

    public static final Schema<Object> ToolState = Schema.<Object>union(
            ToolStateStreaming, ToolStateRunning, ToolStateCompleted, ToolStateError)
        .asTaggedUnion("status");

    public static final Schema<Rec> AssistantTool = Schema.struct(
            "type", Schema.<String>tag("tool"),
            "id", Schema.string(),
            "name", Schema.string(),
            "executed", optional(Schema.bool()),
            "native", optional(Native),
            "state", ToolState,
            "time", Schema.struct(
                "created", DateTimeUtcFromMillis,
                "ran", optional(DateTimeUtcFromMillis),
                "completed", optional(DateTimeUtcFromMillis)))
        .annotate("identifier", "Session.Message.Assistant.Tool");

    public static final Schema<Rec> AssistantText = Schema.struct(
            "type", Schema.<String>tag("text"),
            /** Read by the session search index's SQL (`packages/core/src/session/search-index.ts`); a rename needs its `Version` bumped. */
            "text", Schema.string(),
            "native", optional(Native))
        .annotate("identifier", "Session.Message.Assistant.Text");

    public static final Schema<Rec> AssistantReasoning = Schema.struct(
            "type", Schema.<String>tag("reasoning"),
            "text", Schema.string(),
            "native", optional(Native),
            "time", optional(Schema.struct(
                "created", DateTimeUtcFromMillis,
                "completed", optional(DateTimeUtcFromMillis))))
        .annotate("identifier", "Session.Message.Assistant.Reasoning");

    public static final Schema<Object> AssistantContent = Schema.<Object>union(
            AssistantText, AssistantReasoning, AssistantTool)
        .asTaggedUnion("type");

    public static final Schema<Object> AssistantContentEncoded = Schema.toEncoded(AssistantContent)
        .annotate("identifier", "Session.Message.AssistantContent.Encoded");

    public static final Schema<Rec> AssistantRetry = Schema.struct(
            "attempt", PositiveInt,
            "at", DateTimeUtcFromMillis,
            "error", SessionError.Error)
        .annotate("identifier", "Session.Message.Assistant.Retry");

    public static final Schema<Rec> Assistant = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("assistant"),
            "agent", Agent.ID,
            "model", Model.Ref,
            /** Read by the session search index's SQL (`packages/core/src/session/search-index.ts`); a rename needs its `Version` bumped. */
            "content", Schema.array(AssistantContent),
            "snapshot", optional(Schema.struct(
                "start", optional(Snapshot.ID),
                "end", optional(Snapshot.ID),
                "files", optional(Schema.array(RelativePath)))),
            "finish", optional(LLM.FinishReason),
            "rawFinish", optional(Schema.string()),
            /** Step-level native data, such as a provider's reason for blocking a response. */
            "native", optional(Native),
            "cost", optional(Money.USD),
            "tokens", optional(TokenUsage.Info),
            "error", optional(SessionError.Error),
            "retry", optional(AssistantRetry),
            "time", Schema.struct(
                "created", DateTimeUtcFromMillis,
                /** When the provider streamed the first output token, before the rest of the response. */
                "firstToken", optional(DateTimeUtcFromMillis),
                /** When the provider response body ended, before tool settlement. */
                "streamed", optional(DateTimeUtcFromMillis),
                /** The session search index waits for this before indexing the message (`search-index.ts`). */
                "completed", optional(DateTimeUtcFromMillis))))
        .annotate("identifier", "Session.Message.Assistant");

    private static Map<String, Schema<?>> compactionBase() {
        return Schema.fieldsOf(Map.of(), "type", Schema.<String>tag("compaction"));
    }

    private static Map<String, Schema<?>> compactionBaseFields() {
        return Schema.fieldsOf(compactionBase(), flatten(Base));
    }

    private static Object[] flatten(Map<String, Schema<?>> m) {
        Object[] kv = new Object[m.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : m.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }

    private static final Map<String, Schema<?>> CompactionBase = compactionBaseFields();

    /** Usage of the compaction request itself, not the size of the resulting context. */
    private static final Map<String, Schema<?>> CompactionUsage = Schema.fields(
        "cost", optional(Money.USD),
        "tokens", optional(TokenUsage.Info));

    private static final Schema<Object> CompactionReason = Schema.literals("auto", "manual");

    public static final Schema<Rec> CompactionRunning = Schema.struct(Schema.fieldsOf(CompactionBase,
            "status", Schema.<String>tag("running"),
            "reason", CompactionReason,
            "summary", Schema.string()))
        .annotate("identifier", "Session.Message.Compaction.Running");

    public static final Schema<Rec> CompactionCompleted = Schema.struct(Schema.fieldsOf(
            Schema.fieldsOf(CompactionBase,
                "status", Schema.<String>tag("completed"),
                "reason", CompactionReason,
                "model", optional(Model.Ref),
                /** A provider compaction stores its replacement window in `native.messages`, replayed instead of `summary`. */
                "native", optional(Native),
                /** Read by the session search index's SQL (`packages/core/src/session/search-index.ts`); a rename needs its `Version` bumped. */
                "summary", Schema.string()),
            flatten(CompactionUsage)))
        .annotate("identifier", "Session.Message.Compaction.Completed");

    public static final Schema<Rec> CompactionFailed = Schema.struct(Schema.fieldsOf(
            Schema.fieldsOf(CompactionBase,
                "status", Schema.<String>tag("failed"),
                "reason", CompactionReason,
                "error", SessionError.Error),
            flatten(CompactionUsage)))
        .annotate("identifier", "Session.Message.Compaction.Failed");

    public static final Schema<Object> Compaction = Schema.<Object>union(
            CompactionRunning, CompactionCompleted, CompactionFailed)
        .asTaggedUnion("status")
        .annotate("identifier", "Session.Message.Compaction");

    /**
     * Marks the Session going idle: every step since the previous marker belongs to
     * one turn, including prompts steered in while it was busy. A shutdown does not
     * record one, since the resumed execution continues the same turn.
     */
    public static final Schema<Rec> Idle = Schema.struct(Schema.fieldsOf(Base,
            "type", Schema.<String>tag("idle"),
            "outcome", Schema.literals("succeeded", "failed", "interrupted"),
            "error", optional(SessionError.Error)))
        .annotate("identifier", "Session.Message.Idle");

    public static final Schema<Object> Info = Schema.<Object>union(
            AgentSelected, ModelSelected, LocationSwitched, User, Synthetic, System, Skill, Shell, Assistant,
            Compaction, Idle)
        .annotate("identifier", "Session.Message.Info");

    /** {@code SessionMessage.Type}: the {@code type} tags of {@link #Info}. */
    public static final java.util.List<String> Type = java.util.List.of(
        "agent-switched", "model-switched", "location-switched", "user", "synthetic", "system", "skill", "shell",
        "assistant", "compaction", "idle");

    /** {@link #Info} with {@link #MediaUser} for clients that opt into {@code experimental-media-uri}. */
    public static final Schema<Object> MediaInfo = Schema.<Object>union(
            AgentSelected, ModelSelected, LocationSwitched, MediaUser, Synthetic, System, Skill, Shell, Assistant,
            Compaction, Idle)
        .annotate("identifier", "Session.Message.MediaInfo");
}
