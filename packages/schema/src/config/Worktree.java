package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigWorktree from "./worktree.js"}. */
public final class Worktree {
    private Worktree() {}

    public record Info(String directory) implements Schema.Codec {}

    /** {@code Config.Worktree} schema. */
    public static final Schema<Rec> Info = Schema.struct(
        "directory", Schema.trim().check(Schema.isNonEmpty()).annotate("description",
            "Parent directory for new worktrees, relative to the project's primary checkout when not absolute"))
        .annotate("identifier", "Config.Worktree");
}
