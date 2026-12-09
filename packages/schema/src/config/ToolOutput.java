package opencode.schema.config;

import static opencode.schema.Schema.PositiveInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigToolOutput from "./tool-output.js"}. */
public final class ToolOutput {
    private ToolOutput() {}

    public record Info(Number max_lines, Number max_bytes) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.ToolOutput", Schema.fields(
        "max_lines", optional(PositiveInt),
        "max_bytes", optional(PositiveInt)));
}
