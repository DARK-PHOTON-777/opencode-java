package opencode.schema;

import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as Vcs from "./vcs.js"}. */
public final class Vcs {
    private Vcs() {}

    /** Field {@code default} is a Java keyword; JSON key unchanged. */
    public record Branch(String current, String default_) implements Schema.Codec {}

    public static final Schema<Rec> Branch = Schema.struct(
        "current", optional(Schema.string()),
        "default", optional(Schema.string())).annotate("identifier", "Vcs.Branch");

    public record Info(String provider, Rec branch) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
        "provider", optional(Schema.string()),
        "branch", Branch).annotate("identifier", "Vcs.Info");

    public static final Schema<List<String>> BranchList =
        Schema.array(Schema.string()).annotate("identifier", "Vcs.BranchList");

    public record Base(String name, String ref, String source) implements Schema.Codec {}

    public static final Schema<Rec> Base = Schema.struct(
        "name", Schema.string(),
        "ref", Schema.string(),
        "source", Schema.literals("reflog", "default")).annotate("identifier", "Vcs.Base");

    public static final Schema<Object> Mode =
        Schema.literals("working", "branch", "committed").annotate("identifier", "Vcs.Mode");

    /** How a diff lists untracked files: one by one, or each untracked folder as one {@code dir/} entry. */
    public static final Schema<Object> Untracked =
        Schema.literals("files", "folders").annotate("identifier", "Vcs.Untracked");

    public record FileStatus(String file, Number additions, Number deletions, String status) implements Schema.Codec {}

    public static final Schema<Rec> FileStatus = Schema.struct(
        "file", Schema.string(),
        "additions", NonNegativeInt,
        "deletions", NonNegativeInt,
        "status", Schema.literals("added", "deleted", "modified")).annotate("identifier", "Vcs.FileStatus");
}
