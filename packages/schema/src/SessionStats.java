package opencode.schema;

import effect4j.DateTime;
import effect4j.Schema;
import effect4j.schema.Rec;

/**
 * Upstream {@code export * as SessionStats from "./session-stats.js"}. Types ({@code Activity}, {@code ModelUsage},
 * {@code ToolUsage}, {@code ToolMode}, {@code ToolTotals}, {@code Tools}, {@code Info}) are the decoded {@link Rec} /
 * value of the same-named schema.
 */
public final class SessionStats {
    private SessionStats() {}

    private static final Schema<Number> NonNegativeInt = opencode.schema.Schema.NonNegativeInt;
    private static final Schema<DateTime> DateTimeUtcFromMillis = opencode.schema.Schema.DateTimeUtcFromMillis;

    public static final Schema<Rec> Activity = Schema.struct(
            "date", Schema.string(),
            "steps", NonNegativeInt)
        .annotate("identifier", "SessionStats.Activity");

    public static final Schema<Rec> ModelUsage = Schema.struct(
            "model", Model.Ref,
            "steps", NonNegativeInt,
            "tokens", TokenUsage.Info,
            "cost", Money.USD)
        .annotate("identifier", "SessionStats.ModelUsage");

    public static final Schema<Rec> ToolUsage = Schema.struct(
            "name", Schema.string(),
            "calls", NonNegativeInt,
            "succeeded", NonNegativeInt,
            "failed", NonNegativeInt,
            "unfinished", NonNegativeInt,
            "durationP50", opencode.schema.Schema.optional(Schema.finite()))
        .annotate("identifier", "SessionStats.ToolUsage");

    public static final Schema<Object> ToolMode = Schema.literals("none", "summary", "detail");

    public static final Schema<Rec> ToolTotals = Schema.struct(
            "calls", NonNegativeInt,
            "succeeded", NonNegativeInt,
            "failed", NonNegativeInt,
            "unfinished", NonNegativeInt)
        .annotate("identifier", "SessionStats.ToolTotals");

    public static final Schema<Object> Tools = Schema.<Object>union(
            Schema.struct("mode", Schema.literal("none")),
            Schema.struct("mode", Schema.literal("summary"), "totals", ToolTotals),
            Schema.struct("mode", Schema.literal("detail"), "totals", ToolTotals, "usage", Schema.array(ToolUsage)))
        .annotate("identifier", "SessionStats.Tools");

    public static final Schema<Rec> Info = Schema.struct(
            "range", Schema.struct("from", DateTimeUtcFromMillis, "to", DateTimeUtcFromMillis),
            "sessions", NonNegativeInt,
            "subagents", NonNegativeInt,
            "prompts", NonNegativeInt,
            "steps", NonNegativeInt,
            "tokens", TokenUsage.Info,
            "cost", Money.USD,
            "tools", Tools,
            "activeDays", NonNegativeInt,
            "streak", NonNegativeInt,
            "activity", Schema.array(Activity),
            "models", Schema.array(ModelUsage))
        .annotate("identifier", "SessionStats.Info");
}
