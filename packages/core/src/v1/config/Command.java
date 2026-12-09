package opencode.core.v1.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Port of v1/config/command.ts (namespace {@code ConfigCommandV1}). */
public final class Command {
    private Command() {}

    public static final Schema<Rec> Info = Schema.struct(
            "template", Schema.string(),
            "description", Schema.optional(Schema.string()),
            "agent", Schema.optional(Schema.string()),
            "model", Schema.optional(Schema.string()),
            "variant", Schema.optional(Schema.string()),
            "subtask", Schema.optional(Schema.bool()));
}
