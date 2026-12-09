package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Command from "./command.js"}. {@code Event = { Updated, Definitions }} -> nested {@link Event}. */
public final class Command {
    private Command() {}

    private static final opencode.schema.Event.Definition Updated = ephemeral("command.updated", Map.of());

    public record Info(String name, String description) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "name", Schema.string(),
            "description", optional(Schema.string()))
        .annotate("identifier", "Command.Info");

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Command.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Command.Updated);
    }
}
