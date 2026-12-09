package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as SessionEvent from "./session-event.js"}.
 * Namespaces ({@code Execution, Skill, Shell, Step, Text, Reasoning, Tool (+Tool.Input), Compaction, RevertEvent}) are
 * nested static classes; their members keep the upstream names. Sibling modules shadowed by those names
 * ({@code Skill}, {@code Shell}, {@code Tool}) are referenced fully qualified.
 * Upstream {@code type X = typeof X.Type} aliases have no Java counterpart (decoded values are {@link Rec}).
 * {@code Schema.Union(..., { mode: "oneOf" })} is a plain union in the shim.
 * Assumes {@link Event.Definition} exposes {@code schema()}, {@code data()}, {@code durability()} (see status notes).
 */
public final class SessionEvent {
    private SessionEvent() {}

    private static final Map<String, Schema<?>> Base = Schema.fields("sessionID", SessionId.SessionID);

    private static <S> Schema<S> opt(Schema<S> s) {
        return opencode.schema.Schema.optional(s);
    }

    private static Object[] flat(Map<String, Schema<?>> fields) {
        Object[] kv = new Object[fields.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : fields.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }

    /** {@code { ...base, k: v, ... }}. */
    private static Map<String, Schema<?>> with(Map<String, Schema<?>> base, Object... kv) {
        return Schema.fieldsOf(base, kv);
    }

    /** {@code options}: durable aggregate "sessionID", version 1. */
    private static Event.Definition durable(String type, Map<String, Schema<?>> schema) {
        return Event.durable(type, new Event.Durable(1, "sessionID"), schema);
    }

    /** Durable aggregate "sessionID", explicit version. */
    private static Event.Definition durable(String type, int version, Map<String, Schema<?>> schema) {
        return Event.durable(type, new Event.Durable(version, "sessionID"), schema);
    }

    private static Event.Definition ephemeral(String type, Map<String, Schema<?>> schema) {
        return Event.ephemeral(type, schema);
    }

    public static final Event.Definition Created = durable("session.created", with(Base,
        "projectID", Project.ID,
        "location", Location.Ref,
        "subpath", opt(opencode.schema.Schema.RelativePath),
        "parentID", opt(SessionId.SessionID),
        "slug", Schema.string(),
        "title", opt(Schema.string()),
        "agent", opt(Agent.ID),
        "model", opt(Model.Ref),
        /** Host-supplied annotations resolved at creation, including any inherited from a parent. */
        "metadata", opt(SessionMetadata.SessionMetadata),
        "permissions", opt(Permission.Ruleset),
        "version", Schema.string()));

    public static final Event.Definition AgentSelected = durable("session.agent.selected", with(Base,
        "agent", Agent.ID,
        "previous", opt(Agent.ID)));

    public static final Event.Definition ModelSelected = durable("session.model.selected", with(Base,
        "model", Model.Ref,
        "previous", opt(Model.Ref)));

    public static final Event.Definition Moved = durable("session.moved", with(Base, flat(SessionInbox.MovePayload.fields())));

    public static final Event.Definition Renamed = durable("session.renamed", with(Base, "title", Schema.string()));

    public static final Event.Definition MetadataUpdated =
        durable("session.metadata.updated", with(Base, "metadata", SessionMetadata.SessionMetadata));

    public static final Event.Definition Permissions =
        durable("session.permissions", with(Base, "permissions", Permission.Ruleset));

    public static final Event.Definition Viewed = durable("session.viewed", with(Base,
        /** Epoch-millisecond idle watermark the viewer observed; projection never marks a newer idle transition viewed. */
        "idle", Schema.finite()));

    public static final Event.Definition Archived = durable("session.archived", Base);

    public static final Event.Definition Unarchived = durable("session.unarchived", Base);

    // Replay-only: older releases allowed replacing completed assistant content.
    public static final Event.Definition MessageContentUpdated = durable("session.message.content.updated", with(Base,
        "messageID", SessionMessage.ID,
        // Public events are framed directly, so timestamps must already be encoded.
        "content", Schema.array(SessionMessage.AssistantContentEncoded)));

    public static final Event.Definition UsageRecorded = durable("session.usage.recorded", with(Base,
        "source", Schema.literals("title", "compaction", "generate"),
        "cost", Money.USD,
        "tokens", TokenUsage.Info));

    public static final Event.Definition UsageUpdated = ephemeral("session.usage.updated", with(Base,
        "cost", Money.USD,
        "tokens", TokenUsage.Info));

    public static final Event.Definition Deleted = durable("session.deleted", 2, Base);

    public static final Event.Definition Forked = durable("session.forked", 2, with(Base,
        "parentID", SessionId.SessionID,
        "boundary", SessionFork.Boundary,
        "instructions", opt(Instruction.Values),
        "instructionEntries", opt(InstructionEntry.Snapshot)));

    private static final Map<String, Schema<?>> InboxRef = with(Base, "inboxID", SessionMessage.ID);

    public static final Event.Definition InboxDelivered = durable("session.inbox.delivered", InboxRef);

    public static final Event.Definition InboxEnqueued =
        durable("session.inbox.enqueued", with(InboxRef, "item", SessionInbox.Item));

    public static final Event.Definition InboxCancelled = durable("session.inbox.cancelled", InboxRef);

    public static final Event.Definition InboxDeliveryChanged =
        durable("session.inbox.delivery.changed", with(InboxRef, "delivery", SessionInbox.Delivery));

    public static final class Execution {
        private Execution() {}

        public static final Event.Definition Started = durable("session.execution.started", Base);

        public static final Event.Definition Succeeded = durable("session.execution.succeeded", Base);

        public static final Event.Definition Failed =
            durable("session.execution.failed", with(Base, "error", SessionError.Error));

        public static final Event.Definition Interrupted = durable("session.execution.interrupted", with(Base,
            "reason", Schema.literals("user", "shutdown", "superseded", "inactivity")));
    }

    public static final Event.Definition InstructionsUpdated = durable("session.instructions.updated", 2, with(Base,
        "delta", Instruction.Delta,
        /*
         * The rendered chronological update shown to the model, frozen at emit time.
         * Absent for the initial baseline observation and for deltas that render empty.
         */
        "text", opt(Schema.string())));

    public static final Event.Definition Synthetic = durable("session.synthetic", with(Base,
        "text", Schema.string(),
        "description", opt(Schema.string()),
        "metadata", opt(Schema.record(Schema.string(), Schema.unknown()))));

    public static final class Skill {
        private Skill() {}

        public static final Event.Definition Activated = durable("session.skill.activated", with(Base,
            "id", opencode.schema.Skill.ID,
            "name", opencode.schema.Skill.Name,
            "text", Schema.string()));
    }

    public static final class Shell {
        private Shell() {}

        public static final Event.Definition Started = durable("session.shell.started", with(Base,
            "shell", opencode.schema.Shell.Info));

        public static final Event.Definition Ended = durable("session.shell.ended", with(Base,
            "shell", opencode.schema.Shell.Info,
            "output", opencode.schema.Shell.Output));
    }

    public static final class Step {
        private Step() {}

        public static final Event.Definition Started = durable("session.step.started", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "agent", Agent.ID,
            "model", Model.Ref,
            "snapshot", opt(Snapshot.ID),
            /** Request dispatch time, before waiting for provider output. */
            "started", opencode.schema.Schema.NonNegativeInt));

        /** Records when the provider streamed the first output token, before the rest of the response. */
        public static final Event.Definition FirstToken = durable("session.step.first-token", with(Base,
            "assistantMessageID", SessionMessage.ID));

        /** Records the provider response-body boundary independently of tool settlement. */
        public static final Event.Definition Streamed = durable("session.step.streamed", with(Base,
            "assistantMessageID", SessionMessage.ID));

        public static final Event.Definition Ended = durable("session.step.ended", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "finish", LLM.FinishReason,
            "rawFinish", opt(Schema.string()),
            "native", opt(SessionMessage.Native),
            "cost", Money.USD,
            "tokens", TokenUsage.Info,
            "snapshot", opt(Snapshot.ID),
            "files", opt(Schema.array(opencode.schema.Schema.RelativePath))));

        public static final Event.Definition Failed = durable("session.step.failed", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "error", SessionError.Error,
            "finish", opt(Schema.literals("content-filter")),
            "rawFinish", opt(Schema.string()),
            "native", opt(SessionMessage.Native),
            "cost", opt(Money.USD),
            "tokens", opt(TokenUsage.Info),
            "snapshot", opt(Snapshot.ID),
            "files", opt(Schema.array(opencode.schema.Schema.RelativePath))));
    }

    public static final class Text {
        private Text() {}

        public static final Event.Definition Started = durable("session.text.started", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt));

        // Stream fragments are live-only; Text.Ended is the replayable full-value boundary.
        public static final Event.Definition Delta = ephemeral("session.text.delta", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt,
            "delta", Schema.string()));

        public static final Event.Definition Ended = durable("session.text.ended", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt,
            "text", Schema.string(),
            "native", opt(SessionMessage.Native)));
    }

    public static final class Reasoning {
        private Reasoning() {}

        public static final Event.Definition Started = durable("session.reasoning.started", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt,
            "native", opt(SessionMessage.Native)));

        // Stream fragments are live-only; Reasoning.Ended is the replayable full-value boundary.
        public static final Event.Definition Delta = ephemeral("session.reasoning.delta", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt,
            "delta", Schema.string()));

        public static final Event.Definition Ended = durable("session.reasoning.ended", with(Base,
            "assistantMessageID", SessionMessage.ID,
            "ordinal", opencode.schema.Schema.NonNegativeInt,
            "text", Schema.string(),
            "native", opt(SessionMessage.Native)));
    }

    public static final class Tool {
        private Tool() {}

        private static final Map<String, Schema<?>> ToolBase = with(Base,
            "assistantMessageID", SessionMessage.ID,
            "id", Schema.string());

        public static final class Input {
            private Input() {}

            public static final Event.Definition Started = durable("session.tool.input.started", with(ToolBase,
                "name", Schema.string()));

            // Stream fragments are live-only; Input.Ended is the replayable raw-input boundary.
            public static final Event.Definition Delta = ephemeral("session.tool.input.delta", with(ToolBase,
                "delta", Schema.string()));

            public static final Event.Definition Ended = durable("session.tool.input.ended", with(ToolBase,
                "text", Schema.string()));
        }

        public static final Event.Definition Called = durable("session.tool.called", with(ToolBase,
            "input", Schema.record(Schema.string(), Schema.unknown()),
            "executed", Schema.bool(),
            "native", opt(SessionMessage.Native)));

        /**
         * A durable execute's data, saved as soon as its start returns. A restarted server waits on it and takes the call
         * over as a background job.
         */
        public static final Event.Definition Durable = durable("session.tool.durable", with(ToolBase,
            "data", Schema.json()));

        /** Live replacement metadata for a running tool. */
        public static final Event.Definition Progress = ephemeral("session.tool.progress", with(ToolBase,
            "metadata", Schema.record(Schema.string(), Schema.json())));

        /** Canonical terminal success: one non-empty model representation plus optional UI metadata. */
        public static final Event.Definition Success = durable("session.tool.success", 2, with(ToolBase,
            "content", Schema.nonEmptyArray(opencode.schema.Tool.Content),
            "metadata", opt(Schema.record(Schema.string(), Schema.json())),
            "executed", Schema.bool(),
            "native", opt(SessionMessage.Native)));

        /**
         * Canonical terminal failure: one error plus the final bounded snapshot of
         * partial progress. The event is self-contained; projection never reaches
         * into ephemeral progress history.
         */
        public static final Event.Definition Failed = durable("session.tool.failed", 2, with(ToolBase,
            "error", SessionError.Error,
            "content", opt(Schema.nonEmptyArray(opencode.schema.Tool.Content)),
            "metadata", opt(Schema.record(Schema.string(), Schema.json())),
            "executed", Schema.bool(),
            "native", opt(SessionMessage.Native)));
    }

    public static final Event.Definition RetryScheduled = durable("session.retry.scheduled", with(Base,
        "assistantMessageID", SessionMessage.ID,
        "attempt", opencode.schema.Schema.PositiveInt,
        "at", opencode.schema.Schema.NonNegativeInt,
        "error", SessionError.Error));

    public static final class Compaction {
        private Compaction() {}

        public static final Event.Definition Started = durable("session.compaction.started", with(Base,
            "reason", Schema.literals("auto", "manual"),
            "inputID", opt(SessionMessage.ID)));

        public static final Event.Definition Delta = ephemeral("session.compaction.delta", with(Base,
            "text", Schema.string()));

        public static final Event.Definition Ended = durable("session.compaction.ended", with(Base,
            "reason", Started.data().fields().get("reason"),
            "model", SessionMessage.CompactionCompleted.fields().get("model"),
            "native", SessionMessage.CompactionCompleted.fields().get("native"),
            "text", Schema.string(),
            // Repeats the internal `session.usage.recorded` figures: that event never reaches clients, and it
            // stays the accounting source for session totals and stats.
            "cost", SessionMessage.CompactionCompleted.fields().get("cost"),
            "tokens", SessionMessage.CompactionCompleted.fields().get("tokens")));

        public static final Event.Definition Failed = durable("session.compaction.failed", with(Base,
            "reason", Started.data().fields().get("reason"),
            "error", SessionError.Error,
            "inputID", opt(SessionMessage.ID),
            "cost", SessionMessage.CompactionFailed.fields().get("cost"),
            "tokens", SessionMessage.CompactionFailed.fields().get("tokens")));
    }

    public static final class RevertEvent {
        private RevertEvent() {}

        public static final Event.Definition Staged =
            durable("session.revert.staged", with(Base, "revert", SessionRevert.Revert));
        public static final Event.Definition Cleared = durable("session.revert.cleared", Base);
        public static final Event.Definition Committed =
            durable("session.revert.committed", with(Base, "to", SessionMessage.ID));
    }

    public static final List<Event.Definition> Definitions = Event.inventory(
        Created,
        AgentSelected,
        ModelSelected,
        Moved,
        Renamed,
        MetadataUpdated,
        Permissions,
        Viewed,
        Archived,
        Unarchived,
        UsageUpdated,
        Deleted,
        Forked,
        InboxDelivered,
        InboxEnqueued,
        InboxCancelled,
        InboxDeliveryChanged,
        Execution.Started,
        Execution.Succeeded,
        Execution.Failed,
        Execution.Interrupted,
        InstructionsUpdated,
        Synthetic,
        Skill.Activated,
        Shell.Started,
        Shell.Ended,
        Step.Started,
        Step.FirstToken,
        Step.Streamed,
        Step.Ended,
        Step.Failed,
        Text.Started,
        Text.Delta,
        Text.Ended,
        Reasoning.Started,
        Reasoning.Delta,
        Reasoning.Ended,
        Tool.Input.Started,
        Tool.Input.Delta,
        Tool.Input.Ended,
        Tool.Called,
        Tool.Durable,
        Tool.Progress,
        Tool.Success,
        Tool.Failed,
        RetryScheduled,
        Compaction.Started,
        Compaction.Delta,
        Compaction.Ended,
        Compaction.Failed,
        RevertEvent.Staged,
        RevertEvent.Cleared,
        RevertEvent.Committed);

    // Internal and replay-only events are excluded from the public manifest.
    public static final List<Event.Definition> DurableDefinitions = durableDefinitions();

    private static List<Event.Definition> durableDefinitions() {
        List<Event.Definition> all = new ArrayList<>();
        for (Event.Definition definition : Definitions) {
            if (definition.durability().equals("durable")) all.add(definition);
        }
        all.add(UsageRecorded);
        all.add(MessageContentUpdated);
        return Event.inventory(all.toArray(new Event.Definition[0]));
    }

    public static final List<Event.Definition> EphemeralDefinitions = ephemeralDefinitions();

    private static List<Event.Definition> ephemeralDefinitions() {
        List<Event.Definition> all = new ArrayList<>();
        for (Event.Definition definition : Definitions) {
            if (definition.durability().equals("ephemeral")) all.add(definition);
        }
        return Event.inventory(all.toArray(new Event.Definition[0]));
    }

    private static List<Schema<?>> schemas(List<Event.Definition> definitions) {
        List<Schema<?>> out = new ArrayList<>();
        for (Event.Definition definition : definitions) out.add(definition.schema());
        return out;
    }

    public static final Schema<Object> Durable = Schema.<Object>union(schemas(DurableDefinitions))
        .annotate("identifier", "Session.Event.Durable")
        .pipe(Schema.<Object>toTaggedUnion("type"));

    public static final Schema<Object> All = Schema.<Object>union(
            allMembers())
        .pipe(Schema.<Object>toTaggedUnion("type"));

    private static List<Schema<?>> allMembers() {
        List<Schema<?>> members = new ArrayList<>();
        members.add(Durable);
        members.addAll(schemas(EphemeralDefinitions));
        return members;
    }
}
