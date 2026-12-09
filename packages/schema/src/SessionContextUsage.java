package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/**
 * Upstream {@code export * as SessionContextUsage from "./session-context-usage.js"}. Types are the decoded
 * {@link Rec} (or literal value) of the same-named schema.
 */
public final class SessionContextUsage {
    private SessionContextUsage() {}

    private static final Schema<Number> NonNegativeInt = opencode.schema.Schema.NonNegativeInt;

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    private static <A> Schema<A> named(Schema<A> s, String name) {
        return s.annotate("identifier", "SessionContextUsage." + name);
    }

    public static final Schema<Object> BucketID = named(Schema.literals(
        "codemode", "files", "shell", "agents", "media", "compaction", "notices", "skills", "agents_global",
        "agents_local", "mcp", "cm_catalog", "baseline", "reasoning", "chat"), "BucketID");

    public static final Schema<Rec> Window = named(Schema.struct(
        "measured", NonNegativeInt,
        "limit", NonNegativeInt,
        "compactionTrigger", optional(NonNegativeInt),
        "reserve", optional(NonNegativeInt),
        "lastOutput", NonNegativeInt,
        "lastReasoning", NonNegativeInt,
        "model", optional(Model.Ref)), "Window");

    public static final Schema<Rec> CacheTokens = named(Schema.struct(
        "input", NonNegativeInt,
        "cacheRead", NonNegativeInt,
        "cacheWrite", NonNegativeInt), "CacheTokens");

    public static final Schema<Rec> Cache = named(Schema.struct(
        "last", CacheTokens,
        "session", CacheTokens,
        "misses", NonNegativeInt), "Cache");

    public static final Schema<Rec> MediaDim = named(Schema.struct(
        "width", NonNegativeInt,
        "height", NonNegativeInt,
        "mime", Schema.string()), "MediaDim");

    public static final Schema<Rec> Media = named(Schema.struct(
        "count", NonNegativeInt,
        "bytes", NonNegativeInt,
        "dims", optional(Schema.array(MediaDim))), "Media");

    public static final Schema<Object> PromptSource = named(Schema.literals("live", "estimated"), "PromptSource");

    public static final Schema<Rec> PromptPart = named(Schema.struct(
        "label", Schema.string(),
        "source", Schema.string(),
        "chars", NonNegativeInt,
        "tokens", NonNegativeInt,
        "text", optional(Schema.string())), "PromptPart");

    public static final Schema<Rec> Prompt = named(Schema.struct(
        "source", PromptSource,
        "system", Schema.array(PromptPart),
        "tools", Schema.array(PromptPart)), "Prompt");

    public static final Schema<Object> ItemRefKind = named(Schema.literals(
        "system", "tools", "instruction", "message", "part", "compaction"), "ItemRefKind");

    public static final Schema<Rec> ItemRef = named(Schema.struct(
        "kind", ItemRefKind,
        "source", optional(Schema.string()),
        "messageID", optional(SessionMessage.ID),
        "partID", optional(Schema.string()),
        "index", optional(NonNegativeInt),
        "name", optional(Schema.string()),
        "toolName", optional(Schema.string())), "ItemRef");

    public static final Schema<Rec> BucketItem = named(Schema.struct(
        "id", Schema.string(),
        "label", Schema.string(),
        "tokens", NonNegativeInt,
        "chars", NonNegativeInt,
        "ref", optional(ItemRef),
        "inTok", optional(NonNegativeInt),
        "outTok", optional(NonNegativeInt)), "BucketItem");

    public static final Schema<Rec> Bucket = named(Schema.struct(
        "id", BucketID,
        "tokens", NonNegativeInt,
        "count", NonNegativeInt,
        "items", Schema.array(BucketItem),
        "inTok", optional(NonNegativeInt),
        "outTok", optional(NonNegativeInt)), "Bucket");

    public static final Schema<Rec> Step = named(Schema.struct(
        "seq", NonNegativeInt,
        "messageID", SessionMessage.ID,
        "prompt", NonNegativeInt,
        "input", NonNegativeInt,
        "output", NonNegativeInt,
        "reasoning", NonNegativeInt,
        "cacheRead", NonNegativeInt,
        "cacheWrite", NonNegativeInt,
        "delta", Schema.integer(),
        "primary", optional(BucketID),
        "label", Schema.string()), "Step");

    public static final Schema<Rec> Info = named(Schema.struct(
        "sessionID", Session.ID,
        "throughSeq", NonNegativeInt,
        "compacted", Schema.bool(),
        "compactionCount", NonNegativeInt,
        "estimatedTotal", NonNegativeInt,
        "window", Window,
        "cache", Cache,
        "media", Media,
        "prompt", Prompt,
        "buckets", Schema.array(Bucket),
        "steps", Schema.array(Step)), "Info");

    public static final Schema<Object> RawSlot = named(Schema.literals("system", "tools", "messages"), "RawSlot");

    public static final Schema<Object> RawRole = named(
        Schema.literals("system", "tools", "user", "assistant", "tool"), "RawRole");

    public static final Schema<Rec> RawPart = named(Schema.struct(
        "index", NonNegativeInt,
        "slot", RawSlot,
        "wire", Schema.string(),
        "role", RawRole,
        "category", BucketID,
        "title", Schema.string(),
        "chars", NonNegativeInt,
        "tokens", NonNegativeInt,
        "offsetTokens", NonNegativeInt,
        "meta", optional(Schema.string()),
        "ref", optional(ItemRef),
        "text", optional(Schema.string())), "RawPart");

    public static final Schema<Rec> RawInfo = named(Schema.struct(
        "sessionID", Session.ID,
        "throughSeq", NonNegativeInt,
        "source", PromptSource,
        "model", optional(Model.Ref),
        "measuredPrompt", NonNegativeInt,
        "parts", Schema.array(RawPart)), "RawInfo");
}
