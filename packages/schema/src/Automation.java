package opencode.schema;

import effect4j.Duration;
import effect4j.Exit;
import effect4j.Option;
import effect4j.Schema;
import effect4j.schema.ParseOptions;
import effect4j.schema.Rec;
import effect4j.schema.SchemaError;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Upstream {@code export * as Automation from "./automation.js"}.
 * Statics: {@code ID.create()} -> {@link #ID_create()}. Because {@code Event}/{@code Trigger.Event} clash with
 * {@link opencode.schema.Event}, the schema constant {@link #Event} is this module's {@code Automation.Event}.
 * Known gap: {@code Schema.DurationFromString} is not in the shim; {@link #durationMillis} uses {@code effect4j.Duration.fromInput}.
 */
public final class Automation {
    private Automation() {}

    public static final Schema<String> ID = Schema.string()
        .check(Schema.isStartingWith("aut_"))
        .branded("Automation.ID")
        .annotate("identifier", "Automation.ID");

    /** Upstream statics {@code ID.create}. */
    public static String ID_create() {
        return "aut_" + Identifier.ascending();
    }

    /** Milliseconds in a duration string, or {@code None} when it is not one. */
    public static Option<Long> durationMillis(String value) {
        return Duration.fromInput(value).map(Duration::toMillis);
    }

    /** A duration such as "90 seconds", "5 minutes" or "2 hours". The service validates it, since clients cannot run a custom check. */
    public static final Schema<String> DurationString = Schema.string().annotate(Map.of(
        "identifier", "Automation.Duration",
        "description", "A duration such as \"90 seconds\", \"5 minutes\" or \"2 hours\"."));

    private static final Schema<String> zoneTz = opencode.schema.Schema.optional(Schema.string()).annotate(
        "description", "IANA time zone. Defaults to the configured timezone, then the server's local zone.");

    /** Runs once: at an instant with an offset, a wall-clock time in {@code tz} such as "2026-10-27T09:00", or "in 10 minutes". */
    public static final Schema<Rec> At = Schema.struct(
            "type", Schema.tag("at"),
            "at", Schema.string().annotate("description",
                "An instant with an offset, a wall-clock time in tz such as \"2026-10-27T09:00\", or \"in 10 minutes\"."),
            "tz", zoneTz)
        .annotate("identifier", "Automation.Trigger.At");

    public static final Schema<Rec> Every = Schema.struct(
            "type", Schema.tag("every"), "every", DurationString, "tz", zoneTz)
        .annotate("identifier", "Automation.Trigger.Every");

    public static final Schema<Rec> Cron = Schema.struct(
            "type", Schema.tag("cron"), "cron", Schema.string(), "tz", zoneTz)
        .annotate("identifier", "Automation.Trigger.Cron");

    public static final Schema<Rec> Event = Schema.struct(
            "type", Schema.tag("event"),
            "server", Schema.nonEmptyString(),
            "event", Schema.nonEmptyString(),
            "args", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.json())))
        .annotate("identifier", "Automation.Trigger.Event");

    public static final Schema<Object> Trigger = Schema.<Object>union(At, Every, Cron, Event)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Automation.Trigger")));

    /** Declares a variant field absent, so {@code { session, subagent }} fails instead of silently dropping one. */
    private static final Schema<Object> absent = Schema.optionalKey(Schema.never());

    /** A model written "providerID/modelID", or "providerID/modelID#variant" to include a variant. */
    private static final Schema<String> model = Schema.string()
        .check(Schema.isPattern("^[^/#]+/[^#]+(?:#[^#]+)?$"))
        .annotate("description", "A model written \"providerID/modelID\", or \"providerID/modelID#variant\" to include a variant.");

    /** Where a prompt action goes: an existing Session, or a new child of the creating Session with an agent on every run. */
    public static final Schema<Object> Target = Schema.<Object>union(
            Schema.struct("session", SessionId.SessionID, "subagent", absent, "model", absent),
            Schema.struct("subagent", Agent.ID, "session", absent, "model", opencode.schema.Schema.optional(model)))
        .annotate("identifier", "Automation.Target");

    /** The child Session a {@code { subagent }} run starts, derived from the run so a retry adopts it instead of starting another. */
    public static String runSessionID(String id, int run) {
        return "ses_" + id + "_" + run;
    }

    /** Whether a Session is a {@code { subagent }} run's child, which finishes without reporting to or waking its parent. */
    public static boolean isRunSession(String sessionID) {
        return sessionID.startsWith("ses_aut_");
    }

    public static final Schema<Rec> PromptAction = Schema.struct(
            "type", Schema.tag("prompt"), "prompt", Schema.string(), "to", Target)
        .annotate("identifier", "Automation.Action.Prompt");

    /** Code can hand off one prompt, but cannot choose a Session by id. Reject unknown keys rather than dropping a target. */
    public static final Schema<Rec> CodeResult = Schema.struct(
            "state", opencode.schema.Schema.optional(Schema.json()),
            "done", opencode.schema.Schema.optional(Schema.bool()),
            "send", opencode.schema.Schema.optional(Schema.struct(
                "prompt", Schema.string().check(Schema.isPattern("\\S")),
                "to", opencode.schema.Schema.optional(Schema.struct(
                    "subagent", Agent.ID.check(Schema.isPattern("\\S")),
                    "model", opencode.schema.Schema.optional(model))))))
        .annotate("identifier", "Automation.CodeResult");

    /** Code Mode represents a program that returns nothing as JSON null. Decodes with {@code onExcessProperty: "error"}. */
    public static Exit<Rec, SchemaError> decodeCodeResult(Object input) {
        return Schema.decodeUnknownExit(Schema.<Rec>nullOr(CodeResult), input, ParseOptions.ERROR);
    }

    /**
     * Runs {@code code} in a confined Code Mode runtime with no model call and no {@code fetch}. Tools called statically as
     * {@code tools.<path>(...)} are extracted from the AST and authorized at creation. The program receives
     * {@code input = { state, now, runs, args, event? }} and returns nothing or a {@code CodeResult}.
     */
    public static final Schema<Rec> CodeAction = Schema.struct(
            "type", Schema.tag("code"),
            "code", Schema.string(),
            "args", opencode.schema.Schema.optional(Schema.json()))
        .annotate("identifier", "Automation.Action.Code");

    private static Map<String, Schema<?>> shellFields() {
        return Schema.fields("type", Schema.tag("shell"), "command", Schema.nonEmptyString());
    }

    public static final Schema<Rec> ShellAction = Schema.struct(shellFields())
        .annotate("identifier", "Automation.Action.Shell");

    public static final Schema<Object> Action = Schema.<Object>union(PromptAction, CodeAction, ShellAction)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Automation.Action")));

    public static final Schema<Object> Status =
        Schema.literals("active", "paused", "done").annotate("identifier", "Automation.Status");

    public static final Schema<Object> Outcome =
        Schema.literals("fired", "late", "skipped", "disabled", "failed", "expired").annotate("identifier", "Automation.Outcome");

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "name", Schema.string(),
            "projectID", ProjectId.ProjectID,
            /** The Session that created it, if any. Deleting that Session does not delete the automation. */
            "sessionID", opencode.schema.Schema.optional(SessionId.SessionID),
            "directory", Schema.string(),
            "trigger", Trigger,
            "tz", Schema.string(),
            "action", Action,
            "expires", opencode.schema.Schema.optional(opencode.schema.Schema.DateTimeUtcFromMillis),
            "status", Status,
            "nextDueAt", opencode.schema.Schema.optional(opencode.schema.Schema.DateTimeUtcFromMillis),
            "runCount", opencode.schema.Schema.NonNegativeInt,
            "lastRunAt", opencode.schema.Schema.optional(opencode.schema.Schema.DateTimeUtcFromMillis),
            "lastOutcome", opencode.schema.Schema.optional(Outcome),
            "lastOutput", opencode.schema.Schema.optional(Schema.string()),
            /** True while a shell command or code run is in progress on the server that answered. Prompt runs only enqueue. */
            "running", opencode.schema.Schema.optional(Schema.bool()),
            "state", opencode.schema.Schema.optional(Schema.json()),
            "time", Schema.struct(
                "created", opencode.schema.Schema.DateTimeUtcFromMillis,
                "updated", opencode.schema.Schema.DateTimeUtcFromMillis))
        .annotate("identifier", "Automation.Info");

    public static final Schema<Rec> PromptActionInput = Schema.struct(
            "type", Schema.tag("prompt"),
            "prompt", Schema.string().check(Schema.isMinLength(1)).annotate("description",
                "The message the target Session receives, with enough context to act on it without this conversation."),
            "to", opencode.schema.Schema.optional(Target).annotate("description",
                "Where the prompt goes: { session: \"ses_...\" }, or { subagent: \"<agent>\", model?: \"providerID/modelID\" | \"providerID/modelID#variant\" } to start a new child of the creating Session each run (model overrides the agent's and creating Session's). Defaults to the creating Session."))
        .annotate("identifier", "Automation.PromptActionInput");

    public static final Schema<Rec> CodeActionInput = Schema.struct(
            "type", Schema.tag("code"),
            "code", Schema.string().check(Schema.isMinLength(1)).annotate("description", String.join(" ",
                "Code Mode JavaScript run on each trigger with no model (32 KB output cap).",
                "Call tools statically as tools.<ns>.<tool>(...) or tools[\"ns-name\"].tool(...); each is authorized once at creation to run unattended.",
                "A shell command still running at its timeout is stopped and the call throws; it never moves to the background.",
                "Receives input = { state, now, runs, args } (also globals): state starts null, now is epoch ms, runs counts earlier runs.",
                "Event triggers also receive input.event = { id, timestamp, data }; data follows the event type's payloadSchema.",
                "Return nothing, or { state?, done?, send? }. JSON state is kept for the next run; done: true stops. lastOutput shows the delivery target and any logs.",
                "Return at most one send per run. { send: { prompt } } steers the creating session; { send: { prompt, to: { subagent, model? } } } starts a permitted child that does not report back, where model \"providerID/modelID\" (or \"providerID/modelID#variant\") picks the child's model. No session IDs. Omit send to stay quiet. A rejected send commits neither state nor done.",
                "Example code string: if (runs < 2) return; return { done: true, send: { prompt: \"Three checks elapsed. Review the build.\" } }")),
            "args", opencode.schema.Schema.optional(Schema.json()).annotate("description", "JSON passed to every run as input.args."))
        .annotate("identifier", "Automation.CodeActionInput");

    public static final Schema<Rec> ShellActionInput = Schema.struct(Schema.fieldsOf(
            shellFields(),
            "command", shellFields().get("command").annotate("description",
                "The fixed shell command to run on each trigger without a model.")))
        .annotate("identifier", "Automation.ShellActionInput");

    public static final Schema<Object> ActionInput = Schema.<Object>union(PromptActionInput, CodeActionInput, ShellActionInput)
        .pipe(Schema.<Object>toTaggedUnion("type"), Schema.<Object>annotated(Map.of("identifier", "Automation.ActionInput")));

    /** An automation as callers describe it: a name, when it runs, what it does, and when it stops. */
    public static final Schema<Rec> Request = Schema.struct(
            "name", Schema.string().check(Schema.isMinLength(1)).annotate("description", "A short label shown in lists."),
            "trigger", Trigger.annotate("description",
                "When it runs: { type: \"at\", at: \"in 20 minutes\" | \"2026-10-27T09:00\" }, { type: \"every\", every: \"1 hour\" } or { type: \"cron\", cron: \"0 9 * * 1-5\" }, each with an optional tz. Or { type: \"event\", server, event, args? } for a connected MCP server advertising push delivery."),
            "action", ActionInput.annotate("description",
                "What it does: { type: \"prompt\", prompt, to? } sends a prompt; { type: \"code\", code, args? } runs Code Mode; { type: \"shell\", command } runs a fixed shell command."),
            "expires", opencode.schema.Schema.optional(Schema.string()).annotate("description",
                "When it stops for good: an instant, a wall-clock time in tz, or \"in 8 hours\"."))
        .annotate("identifier", "Automation.Request");

    public static final Schema<Rec> CreateInput = Schema.struct(Schema.fieldsOf(
            Schema.fields(
                // A creating Session supplies the directory, default recipient, and authority for code or child actions.
                "sessionID", opencode.schema.Schema.optional(SessionId.SessionID),
                "directory", opencode.schema.Schema.optional(Schema.string().annotate("description",
                    "Where it runs when there is no Session. Defaults to the server user's home folder."))),
            flat(Request.fields())))
        .annotate("identifier", "Automation.CreateInput");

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
