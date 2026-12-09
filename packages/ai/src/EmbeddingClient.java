package opencode.ai;

import effect4j.Effect;
import effect4j.Eff;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Embedding.EmbeddingRequest;
import opencode.ai.Embedding.EmbeddingResponse;
import opencode.ai.route.ExecutorService;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.Usage;

/**
 * Upstream {@code embedding-client.ts}: runs an embedding request, splitting it when its values exceed the API's
 * {@code maxValues} (the most one HTTP request may carry).
 */
public final class EmbeddingClient {
    private EmbeddingClient() {}

    /** The executor's {@code execute} (upstream {@code Execute}). */
    public interface Execute extends Function<Object, Effect<Object, AIError>> {}

    /** The embedding client (upstream {@code Interface}). */
    public interface Interface {
        Effect<EmbeddingResponse, AIError> generate(EmbeddingRequest request);
    }

    /** Sent a few at a time when a request is split (upstream {@code CONCURRENCY}). */
    static final int CONCURRENCY = 4;

    /** Builds the client over the executor (upstream {@code make}). */
    public static Interface make(ExecutorService.Interface execute) {
        // Gap: the route executor (MediaModel.routeOf / jsonRouteOf, protocol inlineMedia) is not ported yet.
        return request -> Effect.die(new UnsupportedOperationException("embedding route executor not ported"));
    }

    /**
     * Splits a request whose values exceed {@code maxValues} into requests of that size, sent a few at a time, and joins
     * the parts: vectors in value order, usage summed when every part reports it, and each part's metadata in order under
     * {@code native[key].responses} (upstream {@code split}).
     */
    static Function<EmbeddingRequest, Effect<EmbeddingResponse, AIError>> split(
            Integer maxValues, Function<EmbeddingRequest, Effect<EmbeddingResponse, AIError>> generate) {
        return request -> {
            if (maxValues == null || request.values().size() <= maxValues) return generate.apply(request);
            int count = (request.values().size() + maxValues - 1) / maxValues;
            List<Effect<EmbeddingResponse, AIError>> parts = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                List<Object> values = request.values().subList(index * maxValues,
                        Math.min((index + 1) * maxValues, request.values().size()));
                parts.add(generate.apply(new EmbeddingRequest(request.model(), values, request.dimensions(),
                        request.inputType(), request.native_(), request.http())));
            }
            return Effect.forEach(parts, part -> part, Effect.ForEachOptions.concurrency(CONCURRENCY))
                    .map(EmbeddingClient::join);
        };
    }

    /** Joins the per-part responses in order (upstream {@code split}'s join). */
    static EmbeddingResponse join(List<EmbeddingResponse> responses) {
        List<List<Double>> embeddings = new ArrayList<>();
        for (EmbeddingResponse response : responses) embeddings.addAll(response.embeddings());
        Usage usage = null;
        if (responses.stream().allMatch(response -> response.usage() != null)) {
            for (EmbeddingResponse response : responses) usage = addUsage(usage, response.usage());
        }
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (EmbeddingResponse response : responses) {
            if (response.native_() != null) keys.addAll(response.native_().keySet());
        }
        Map<String, Map<String, Object>> native_ = null;
        if (!keys.isEmpty()) {
            native_ = new LinkedHashMap<>();
            for (String key : keys) {
                List<Object> parts = new ArrayList<>();
                for (EmbeddingResponse response : responses) {
                    Object part = response.native_() == null ? null : response.native_().get(key);
                    parts.add(part == null ? Map.of() : part);
                }
                native_.put(key, Map.of("responses", parts));
            }
        }
        return new EmbeddingResponse(embeddings, usage, native_);
    }

    /**
     * Sums two usages field by field (upstream {@code addUsage} from loop.ts). Pending the loop port: the token and search
     * counters are summed, the modality meters, cost and native metadata are taken from {@code total}.
     */
    static Usage addUsage(Usage total, Usage step) {
        if (total == null || step == null) return total != null ? total : step;
        return new Usage(
                sum(total.contextTokens(), step.contextTokens()),
                sum(total.inputTokens(), step.inputTokens()),
                sum(total.outputTokens(), step.outputTokens()),
                sum(total.nonCachedInputTokens(), step.nonCachedInputTokens()),
                sum(total.cacheReadInputTokens(), step.cacheReadInputTokens()),
                sum(total.cacheWriteInputTokens(), step.cacheWriteInputTokens()),
                sum(total.reasoningTokens(), step.reasoningTokens()),
                sum(total.totalTokens(), step.totalTokens()),
                sum(total.webSearches(), step.webSearches()),
                total.image(), total.audio(), total.video(), total.experimental(), total.cost(), total.native_());
    }

    private static Double sum(Double a, Double b) {
        if (a == null && b == null) return null;
        return (a == null ? 0 : a) + (b == null ? 0 : b);
    }
}
