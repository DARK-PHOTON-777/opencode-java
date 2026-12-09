package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as WebSearch from "./websearch.js"}. */
public final class Websearch {
    private Websearch() {}

    public static final Schema<String> ID = Schema.string()
        .branded("WebSearch.ID")
        .annotate("identifier", "WebSearch.ID");

    public record Provider(String id, String name) implements Schema.Codec {}

    public static final Schema<Rec> Provider = Schema.struct(
            "id", ID,
            "name", Schema.string())
        .annotate("identifier", "WebSearch.Provider");

    /** {@code Input}: providerID may be null. */
    public record Input(String query, String providerID) implements Schema.Codec {}

    public static final Schema<Rec> Input = Schema.struct(
            "query", Schema.string(),
            "providerID", optional(ID))
        .annotate("identifier", "WebSearch.Input");

    /** {@code Pick<Input, "query">}. */
    public record ProviderInput(String query) implements Schema.Codec {}

    public record ResultTime(Number published) implements Schema.Codec {}

    /** {@code Result}: title/content may be null. */
    public record Result(String url, String title, String content, ResultTime time) implements Schema.Codec {}

    public static final Schema<Rec> Result = Schema.struct(
            "url", Schema.string(),
            "title", optional(Schema.string()),
            "content", optional(Schema.string()),
            "time", Schema.struct(
                "published", optional(Schema.finite()).annotate("description",
                    "Publication time in milliseconds since the Unix epoch")))
        .annotate("identifier", "WebSearch.Result");

    public record Response(String providerID, List<Result> results) implements Schema.Codec {}

    public static final Schema<Rec> Response = Schema.clazz("WebSearch.Response", Schema.fields(
        "providerID", ID,
        "results", Schema.array(Result)));

    private static final opencode.schema.Event.Definition Updated = ephemeral("websearch.updated", Map.of());

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Websearch.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = inventory(Websearch.Updated);
    }
}
