package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Effect;
import effect4j.Http;
import java.util.Map;
import opencode.ai.Embedding.EmbeddingRequest;
import opencode.ai.Embedding.EmbeddingResponse;

/** Upstream {@code ai/src/route/embedding.ts}, exported as the namespace {@code EmbeddingRoute}. */
public final class Embedding {
    private Embedding() {}

    /** One embedding API: how a request becomes its JSON body and how its response becomes an EmbeddingResponse. */
    public interface Protocol {
        String id();

        String name();

        /** {@code body.from}. */
        Effect<Map<String, Object>, AIError> bodyFrom(EmbeddingRequest request);

        /** {@code response.decode}. */
        Effect<EmbeddingResponse, AIError> responseDecode(Http.Response response, ResponseContext context);
    }

    /** The context {@code response.decode} receives. */
    public record ResponseContext(EmbeddingRequest request, String metadataKey) {}

    /** {@code protocol(input)} is the identity; it exists to type-check a literal. */
    public static Protocol protocol(Protocol input) {
        return input;
    }
}
