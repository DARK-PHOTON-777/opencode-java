package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code schema/src/session-revert.ts} (no namespace export; {@code Session} re-exports {@code Revert}).
 * Types {@code Revert} and {@code RevertV1} are the decoded {@link Rec} of the same-named schema.
 */
public final class SessionRevert {
    private SessionRevert() {}

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    public static final Schema<Rec> Revert = Schema.struct(
            "messageID", SessionMessage.ID,
            /** Legacy V1 compatibility state. */
            "partID", optional(Schema.string()),
            "snapshot", optional(Snapshot.ID),
            "files", optional(Schema.array(FileDiff.Info)))
        .annotate("identifier", "Session.Revert");

    private static final Schema<Rec> FileDiffV1 = Schema.struct(
        "path", Schema.string(),
        "status", Schema.literals("added", "modified", "deleted"),
        "additions", Schema.finite(),
        "deletions", Schema.finite(),
        "patch", Schema.string());

    public static final Schema<Rec> RevertV1 = Schema.struct(
            "messageID", SessionMessage.ID,
            "partID", optional(Schema.string()),
            "snapshot", optional(Schema.string()),
            "diff", optional(Schema.string()),
            "files", optional(Schema.array(FileDiffV1)))
        .annotate("identifier", "Session.RevertV1");

    private static Rec wrap(String source, Rec revert) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", source);
        m.put("revert", revert);
        return new Rec(m);
    }

    private static final Schema<Rec> PersistedCurrent = Revert.pipe(
        Schema.<Rec, Rec, Rec>decodeTo(
            Schema.struct("source", Schema.<String>tag("current"), "revert", Schema.toType(Revert)),
            revert -> wrap("current", revert),
            value -> value.rec("revert")));

    private static final Schema<Rec> PersistedLegacy = RevertV1.pipe(
        Schema.<Rec, Rec, Rec>decodeTo(
            Schema.struct("source", Schema.<String>tag("legacy"), "revert", Schema.toType(RevertV1)),
            revert -> wrap("legacy", revert),
            value -> value.rec("revert")));

    private static Rec fromLegacy(Rec legacy) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageID", legacy.get("messageID"));
        if (legacy.has("partID")) m.put("partID", legacy.get("partID"));
        String snapshot = legacy.has("snapshot") ? legacy.str("snapshot") : null;
        if (snapshot != null && !snapshot.isEmpty()) m.put("snapshot", snapshot);
        if (legacy.has("files")) {
            List<Object> files = new ArrayList<>();
            for (Rec file : legacy.recs("files")) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("file", file.get("path"));
                f.put("status", file.get("status"));
                f.put("additions", file.get("additions"));
                f.put("deletions", file.get("deletions"));
                f.put("patch", file.get("patch"));
                files.add(new Rec(f));
            }
            m.put("files", files);
        }
        return new Rec(m);
    }

    /** Storage decoder for revert state written before FileDiff became canonical. */
    public static final Schema<Rec> PersistedRevert = Schema.<Rec>union(PersistedCurrent, PersistedLegacy)
        .asTaggedUnion("source")
        .pipe(Schema.<Rec, Rec, Rec>decodeTo(
            Schema.toType(Revert),
            persisted -> "current".equals(persisted.get("source")) ? persisted.rec("revert") : fromLegacy(persisted.rec("revert")),
            revert -> wrap("current", revert)))
        .annotate("identifier", "Session.Revert.Persisted");
}
