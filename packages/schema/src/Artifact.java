package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Artifact from "./artifact.js"}. Statics: {@code ID.create()} -> {@link #ID_create()}. */
public final class Artifact {
    private Artifact() {}

    public static final Schema<String> ID = Schema.string()
        .check(Schema.isStartingWith("art_"))
        .branded("Artifact.ID")
        .annotate("identifier", "Artifact.ID");

    public static String ID_create() {
        return Schema.decodeUnknownSync(ID, "art_" + Identifier.ascending());
    }

    public static final Schema<String> ProviderID = Schema.trim()
        .check(Schema.isNonEmpty())
        .branded("Artifact.ProviderID")
        .annotate("identifier", "Artifact.ProviderID");

    public static final Schema<Object> Capability = Schema.literals(
            "static", "spa", "server-code", "sqlite", "kv", "blob", "cron", "durable-objects")
        .annotate("identifier", "Artifact.Capability");

    /** Who can open an artifact: people who reach this server, the provider's signed-in members, or anyone. */
    public static final Schema<Object> Visibility = Schema.literals("local", "private", "public")
        .annotate("identifier", "Artifact.Visibility");

    public record Provider(String id, String name, List<String> capabilities, List<String> audiences,
        String defaultAudience, Boolean default_) implements Schema.Codec {}

    public static final Schema<Rec> Provider = Schema.struct(
            "id", ProviderID,
            "name", Schema.string(),
            "capabilities", Schema.array(Capability),
            "audiences", Schema.array(Visibility),
            // The visibility a new artifact gets when its create names none.
            "defaultAudience", Visibility,
            "default", Schema.bool())
        .annotate("identifier", "Artifact.Provider");

    /** {@code Binding}: migrations may be null. */
    public record Binding(String name, String kind, List<String> migrations) implements Schema.Codec {}

    public static final Schema<Rec> Binding = Schema.struct(
            "name", Schema.string(),
            "kind", Schema.literals("sqlite", "kv", "blob"),
            // Folders of SQL files applied in name order before the server code deploys.
            "migrations", optional(Schema.array(Schema.string())))
        .annotate("identifier", "Artifact.Binding");

    public record Cron(String schedule, String path) implements Schema.Codec {}

    public static final Schema<Rec> Cron = Schema.struct(
            "schedule", Schema.string(),
            "path", optional(Schema.string()))
        .annotate("identifier", "Artifact.Cron");

    /** What an artifact deploys, from its {@code artifact.json}. Without one, every file is a public static asset. */
    public record Manifest(String assets, Boolean spa, String server, List<Binding> bindings, List<Cron> crons)
        implements Schema.Codec {}

    public static final Schema<Rec> Manifest = Schema.struct(
            // The folder served as public files.
            "assets", optional(Schema.string()),
            // Serves `index.html` for paths that match no file.
            "spa", Schema.bool(),
            // The server bundle's path.
            "server", optional(Schema.string()),
            "bindings", Schema.array(Binding),
            "crons", Schema.array(Cron))
        .annotate("identifier", "Artifact.Manifest");

    public record Time(Number created, Number updated) implements Schema.Codec {}

    public static final Schema<Rec> Time = Schema.struct(
            "created", Schema.finite(),
            "updated", Schema.finite())
        .annotate("identifier", "Artifact.Time");

    /** {@code Info}: sessionID/visibility may be null. */
    public record Info(String id, String provider, String sessionID, String title, String entry, String url,
        String visibility, Time time) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
            "id", ID,
            "provider", ProviderID,
            "sessionID", optional(SessionId.SessionID),
            "title", Schema.string(),
            "entry", Schema.string(),
            "url", Schema.string(),
            // Unknown for an artifact published before providers declared their audiences.
            "visibility", optional(Visibility),
            "time", Time)
        .annotate("identifier", "Artifact.Info");

    public record Content(Info info, Map<String, String> files, Map<String, Number> omitted, String source)
        implements Schema.Codec {}

    public static final Schema<Rec> Content = Schema.struct(
            "info", Info,
            // UTF-8 text files up to 64 KiB each and 256 KiB in all, by path.
            "files", Schema.record(Schema.string(), Schema.string()),
            // The byte size of each file left out of `files`: binary, or past those limits.
            "omitted", Schema.record(Schema.string(), Schema.finite()),
            // `live` from the provider, or `snapshot` from the copy saved when it was last published.
            "source", Schema.literals("live", "snapshot"))
        .annotate("identifier", "Artifact.Content");

    /** {@code CreateInput}: entry/provider/visibility/sessionID may be null. */
    public record CreateInput(String title, Map<String, String> files, String entry, String provider,
        String visibility, String sessionID) implements Schema.Codec {}

    public static final Schema<Rec> CreateInput = Schema.struct(
            "title", Schema.string(),
            "files", Schema.record(Schema.string(), Schema.string()),
            "entry", optional(Schema.string()),
            "provider", optional(ProviderID),
            // Defaults to the provider's default audience. Updates keep it.
            "visibility", optional(Visibility),
            "sessionID", optional(SessionId.SessionID))
        .annotate("identifier", "Artifact.CreateInput");

    /** {@code UpdateInput}: title/entry/sessionID may be null. */
    public record UpdateInput(String title, Map<String, String> files, String entry, String sessionID)
        implements Schema.Codec {}

    public static final Schema<Rec> UpdateInput = Schema.struct(
            "title", optional(Schema.string()),
            "files", Schema.record(Schema.string(), Schema.string()),
            "entry", optional(Schema.string()),
            "sessionID", optional(SessionId.SessionID))
        .annotate("identifier", "Artifact.UpdateInput");

    private static final opencode.schema.Event.Definition Updated = ephemeral("artifact.updated", Map.of());

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Artifact.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Artifact.Updated);
    }
}
