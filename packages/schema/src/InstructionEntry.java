package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as InstructionEntry from "./instruction-entry.js"}. */
public final class InstructionEntry {
    private InstructionEntry() {}

    /**
     * Slash-free client-facing key for one API-managed instruction entry. The server derives the namespaced
     * Instructions key as {@code api/<key>}.
     */
    public static final Schema<String> Key = Schema.string()
        .check(Schema.isPattern("^[a-z0-9][a-z0-9._-]*$"))
        .annotate(Map.of(
            "identifier", "InstructionEntry.Key",
            "description", "Instruction entry key (lowercase alphanumerics plus . _ -)"));

    public record Info(String key, Object value) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
        "key", Key,
        "value", Schema.json().annotate("description", "JSON value attached to the session's instructions"))
        .annotate("identifier", "InstructionEntry.Info");

    public record SnapshotEntry(String key, Object value, boolean removed) implements Schema.Codec {}

    private static Map<String, Schema<?>> snapshotFields() {
        Map<String, Schema<?>> m = new LinkedHashMap<>(Info.fields());
        m.put("removed", Schema.bool());
        return m;
    }

    public static final Schema<List<Rec>> Snapshot =
        Schema.array(Schema.struct(snapshotFields())).annotate("identifier", "InstructionEntry.Snapshot");

    public static final int MaxValueBytes = 256 * 1024;

    /** Tagged error {@code InstructionEntryValueTooLargeError} (httpApiStatus 413). */
    public static final class ValueTooLargeError extends TaggedErr {
        public static final String TAG = "InstructionEntryValueTooLargeError";
        public static final int httpApiStatus = 413;
        public static final Schema<TaggedErr> schema = Schema.taggedError(TAG, Schema.fields(
            "actualBytes", Schema.integer(),
            "maxBytes", Schema.integer(),
            "message", Schema.string()));

        public ValueTooLargeError(int actualBytes, int maxBytes, String message) {
            super(TAG, Rec.of("_tag", TAG, "actualBytes", actualBytes, "maxBytes", maxBytes, "message", message),
                r -> r.str("message"));
        }

        public Object actualBytes() { return get("actualBytes"); }
        public Object maxBytes() { return get("maxBytes"); }
    }
}
