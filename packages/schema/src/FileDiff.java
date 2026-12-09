package opencode.schema;

import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as FileDiff from "./file-diff.js"}. */
public final class FileDiff {
    private FileDiff() {}

    public record Info(String file, String patch, Number additions, Number deletions, String status, Boolean more)
        implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
        "file", Schema.string(),
        "patch", Schema.string(),
        "additions", NonNegativeInt,
        "deletions", NonNegativeInt,
        "status", Schema.literals("added", "deleted", "modified"),
        /** Marks the entry a folder listing adds for itself when it stopped before showing or checking every entry. */
        "more", optional(Schema.literal(true))).annotate("identifier", "FileDiff.Info");

    /** V1 snapshot and persisted session diff shape. */
    public record LegacyInfo(String file, String patch, Number additions, Number deletions, String status)
        implements Schema.Codec {}

    public static final Schema<Rec> LegacyInfo = Schema.struct(
        "file", optional(Schema.string()),
        "patch", optional(Schema.string()),
        "additions", Schema.finite(),
        "deletions", Schema.finite(),
        "status", optional(Schema.literals("added", "deleted", "modified"))).annotate("identifier", "FileDiff.LegacyInfo");
}
