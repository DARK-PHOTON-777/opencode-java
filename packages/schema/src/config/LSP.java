package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as ConfigLSP from "./lsp.js"}. */
public final class LSP {
    private LSP() {}

    public static final Schema<Rec> Disabled = Schema.struct("disabled", Schema.literal(true));

    public record Server(List<String> command, List<String> extensions, Boolean disabled, Map<String, String> env,
                         Map<String, Object> initialization) implements Schema.Codec {}

    public static final Schema<Rec> Server = Schema.clazz("Config.LSP.Server", Schema.fields(
        "command", Schema.array(Schema.string()),
        "extensions", optional(Schema.array(Schema.string())),
        "disabled", optional(Schema.bool()),
        "env", optional(Schema.record(Schema.string(), Schema.string())),
        "initialization", optional(Schema.record(Schema.string(), Schema.unknown()))));

    public static final Schema<Object> Entry = Schema.union(Disabled, Server);
    public static final Schema<Object> Info = Schema.union(Schema.bool(), Schema.record(Schema.string(), Entry));
}
