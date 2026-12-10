package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Effect;
import effect4j.Http;
import java.util.Map;
import opencode.ai.Decision.DecisionRequest;
import opencode.ai.Decision.DecisionResponse;

/** Upstream {@code ai/src/route/decision.ts}, exported as the namespace {@code DecisionRoute}. */
public final class Decision {
    private Decision() {}

    /** One decision API: how a request becomes its JSON body and how its response becomes a DecisionResponse. */
    public interface Protocol {
        String id();

        String name();

        /** The host only takes inline data, so URL media is downloaded before {@code body.from}. */
        default Boolean inlineMedia() {
            return null;
        }

        /** {@code body.from}. */
        Effect<Map<String, Object>, AIError> bodyFrom(DecisionRequest request);

        /** {@code response.decode}. */
        Effect<DecisionResponse, AIError> responseDecode(Http.Response response, ResponseContext context);
    }

    /** The context {@code response.decode} receives. */
    public record ResponseContext(DecisionRequest request, String metadataKey) {}

    /** {@code protocol(input)} is the identity; it exists to type-check a literal. */
    public static Protocol protocol(Protocol input) {
        return input;
    }
}
