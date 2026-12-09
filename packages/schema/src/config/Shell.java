package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigShell from "./shell.js"}. */
public final class Shell {
    private Shell() {}

    public record Option(String path, String name, boolean acceptable) implements Schema.Codec {}

    /** {@code ConfigShell.Option} schema. */
    public static final Schema<Rec> Option = Schema.struct(
        "path", Schema.string(),
        "name", Schema.string(),
        "acceptable", Schema.bool()).annotate("identifier", "ConfigShell.Option");
}
