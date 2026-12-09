package opencode.ai;

import effect4j.Effect;
import effect4j.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

/**
 * Upstream {@code embedding.ts}: the input, model, request and response of an embedding call.
 *
 * <p>An embedding value is text (a Java {@code String}) or a {@link Media.Asset}; the input form also accepts plain
 * media data, normalized by {@link Media#make(Object)}.
 */
public final class Embedding {
    private Embedding() {}

    /** Stand-in for {@code Media.AssetSchema} until the media port defines it: a decoded asset is a {@link Media.Asset}. */
    static final Schema<Object> ASSET = Schema.declare(value -> value instanceof Media.Asset, "Media.Asset");

    /** One value to embed: text, or a media asset for hosts that embed images, audio or documents. */
    public static final Schema<Object> EmbeddingValue = Schema.union(Schema.string(), ASSET);

    /** What the vectors are for: a search {@code query}, or a {@code document} stored to be searched. */
    public enum EmbeddingInputType {
        QUERY("query"), DOCUMENT("document");

        private final String value;

        EmbeddingInputType(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    /** A model on an embedding API: the plain {@code Model} record of kind {@code embedding}. */
    public static final Schema<Object> EmbeddingModelSchema =
            Schema.declare(value -> Model.isModel(value, "embedding"), "Embedding.Model");

    /** A normalized embedding request, the plain object {@code Embedding.request(...)} returns. */
    public record EmbeddingRequest(Model model, List<Object> values, Integer dimensions,
                                   EmbeddingInputType inputType, Map<String, Map<String, Object>> native_,
                                   Options.RequestHttpOptions http) {}

    /** Input accepted by {@code Embedding.request} and {@code generate}; values may be plain media data. */
    public record EmbeddingRequestInput(Model model, List<Object> values, Integer dimensions,
                                        EmbeddingInputType inputType, Map<String, Map<String, Object>> native_,
                                        Options.RequestHttpOptions http) {}

    /** Vectors (one per value, in value order), usage and per-part metadata (upstream {@code EmbeddingResponse}). */
    public record EmbeddingResponse(List<List<Double>> embeddings, Usage usage, Map<String, Map<String, Object>> native_) {}

    /** Normalize embedding request input into a plain {@link EmbeddingRequest}; non-string values become assets. */
    public static EmbeddingRequest request(EmbeddingRequestInput input) {
        List<Object> values = new ArrayList<>(input.values().size());
        for (Object value : input.values()) {
            values.add(value instanceof String ? value : Media.make(value, null));
        }
        return new EmbeddingRequest(input.model(), values, input.dimensions(), input.inputType(), input.native_(),
                input.http());
    }

    /** Calls the embedding API on the model in the AI service (upstream {@code generate}). */
    public static Effect<EmbeddingResponse, AIError> generate(EmbeddingRequestInput input) {
        return Effect.suspend(() -> AIService.TAG.use(ai -> ai.embedding().generate(request(input))));
    }
}
