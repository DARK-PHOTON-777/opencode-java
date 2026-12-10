package opencode.ai.protocols;

// Port of ai/src/protocols/openai-embeddings.ts (`export const OpenAIEmbeddings = { protocol, api }`).
//
// The OpenAI embeddings wire format, shared by any host of it. Text only: media values fail typed.
// The response is read through Jackson rather than a Schema struct; the field rules are the same.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Http;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.Api;
import opencode.ai.Embedding.EmbeddingRequest;
import opencode.ai.Embedding.EmbeddingResponse;
import opencode.ai.protocols.utils.MediaUsage;
import opencode.ai.route.Embedding.ResponseContext;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Options;
import opencode.util.Base64;

public final class OpenAIEmbeddings {
    private OpenAIEmbeddings() {}

    static final String ID = "openai-embeddings";
    static final String NAME = "OpenAI Embeddings";
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = "/embeddings";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final MediaProtocol.Identity ROUTE = MediaProtocol.identity(ID, NAME, "openai");

    /** The provider-native record as a JSON object (upstream spreads {@code native} as-is). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> asJson(Map<String, ?> value) {
        return value == null ? null : (Map<String, Object>) (Map<?, ?>) value;
    }

    /** The name of the model's API, read from its fields; null when absent. */
    static String apiName(opencode.ai.Model model) {
        Object api = model.fields() == null ? null : model.fields().get("api");
        if (api instanceof Map<?, ?> map && map.get("name") != null) return String.valueOf(map.get("name"));
        if (api instanceof opencode.ai.Api.Any any) return String.valueOf(apiNameOf(any));
        return null;
    }

    static String apiNameOf(opencode.ai.Api.Any any) {
        return switch (any) {
            case opencode.ai.Api.Http h -> h.name();
            case opencode.ai.Api.Media m -> m.name();
            case opencode.ai.Api.Decision d -> d.name();
            case opencode.ai.Api.Embedding e -> e.name();
        };
    }

    /** {@code fromRequest}: text values only; anything else is an unsupported operation. */
    static Effect<Map<String, Object>, AIError> fromRequest(EmbeddingRequest request) {
        List<Object> input = new ArrayList<>();
        for (Object value : request.values()) {
            if (value instanceof String s) input.add(s);
        }
        if (input.size() != request.values().size())
            return Effect.fail(Shared.unsupportedOperation("embedding.media", NAME
                    + " embeds text only; pass media values to a host with a multimodal embedding API",
                    request.model().provider(), apiName(request.model()), null));
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("encoding_format", "float");
        Map<String, Object> httpBody = request.http() == null ? null : request.http().body();
        Map<String, Object> merged = Options.mergeJsonRecords(defaults, asJson(request.native_()), httpBody);
        Map<String, Object> body = new LinkedHashMap<>(merged);
        body.put("model", request.model().id());
        body.put("input", input);
        if (request.dimensions() != null) body.put("dimensions", request.dimensions());
        return Effect.succeed(body);
    }

    /** Decodes one embedding: a number array, or base64 little-endian float32 bytes. */
    static Effect<List<Double>, AIError> embedding(JsonNode node, MediaProtocol.Text output) {
        if (node.isArray()) {
            List<Double> values = new ArrayList<>();
            for (JsonNode item : node) {
                if (!item.isNumber()) return Effect.fail(output.invalid(NAME + " returned an invalid response", null));
                values.add(item.asDouble());
            }
            return Effect.succeed(values);
        }
        if (node.isTextual()) {
            try {
                byte[] bytes = Base64.base64ToBytes(node.asText());
                if (bytes.length % 4 != 0) throw new IllegalArgumentException("length is not a multiple of 4");
                ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                List<Double> values = new ArrayList<>();
                while (buffer.remaining() >= 4) values.add((double) buffer.getFloat());
                return Effect.succeed(values);
            } catch (IllegalArgumentException cause) {
                return Effect.fail(output.invalid(NAME + " returned an invalid base64 embedding", cause));
            }
        }
        return Effect.fail(output.invalid(NAME + " returned an invalid response", null));
    }

    /**
     * {@code response.decode}: the data sorted by index (array position when absent), then the usage and per-part
     * metadata under the route's metadata key.
     */
    static Effect<EmbeddingResponse, AIError> decodeText(MediaProtocol.Text output, ResponseContext context) {
        JsonNode root;
        try {
            root = MAPPER.readTree(output.body());
        } catch (Exception cause) {
            return Effect.fail(output.invalid(NAME + " returned an invalid response", cause));
        }
        JsonNode data = root == null ? null : root.get("data");
        if (data == null || !data.isArray())
            return Effect.fail(output.invalid(NAME + " returned an invalid response", null));
        List<JsonNode> items = new ArrayList<>();
        for (JsonNode item : data) {
            if (item.get("embedding") == null) return Effect.fail(output.invalid(NAME + " returned an invalid response", null));
            items.add(item);
        }
        List<Integer> positions = new ArrayList<>();
        for (int position = 0; position < items.size(); position++) positions.add(position);
        List<JsonNode> sorted = new ArrayList<>();
        positions.stream()
                .sorted(Comparator.comparingInt(position -> items.get(position).get("index") != null
                        && items.get(position).get("index").isInt()
                                ? items.get(position).get("index").asInt() : position))
                .forEach(position -> sorted.add(items.get(position)));
        JsonNode usage = root.get("usage");
        JsonNode model = root.get("model");
        return Effect.forEach(sorted, item -> embedding(item.get("embedding"), output)).map(embeddings -> {
            Double promptTokens = usage == null ? null : number(usage.get("prompt_tokens"));
            Double totalTokens = usage == null ? null : number(usage.get("total_tokens"));
            Map<String, Object> metadata = new LinkedHashMap<>();
            if (model != null && model.isTextual()) metadata.put("model", model.asText());
            if (usage != null) metadata.put("usage", MAPPER.convertValue(usage, Map.class));
            return new EmbeddingResponse(
                    embeddings,
                    promptTokens == null ? null : MediaUsage.of(promptTokens, null, totalTokens, null, null, null, null),
                    Map.of(context.metadataKey(), metadata));
        });
    }

    private static Double number(JsonNode node) {
        return node != null && node.isNumber() ? node.asDouble() : null;
    }

    /** The protocol, as {@code EmbeddingRoute.protocol({...})}. */
    public static final opencode.ai.route.Embedding.Protocol protocol = new opencode.ai.route.Embedding.Protocol() {
        @Override
        public String id() {
            return ID;
        }

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public Effect<Map<String, Object>, AIError> bodyFrom(EmbeddingRequest request) {
            return fromRequest(request);
        }

        @Override
        public Effect<EmbeddingResponse, AIError> responseDecode(Http.Response response, ResponseContext context) {
            return ROUTE.text(response).flatMap(output -> decodeText(output, context));
        }
    };

    /** The API any host of this format binds with its own base URL and auth. */
    public static final Api.Embedding api = Api.http(new Api.EmbeddingInput(ID, protocol, PATH, null));
}
