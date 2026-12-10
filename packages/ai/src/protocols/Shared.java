package opencode.ai.protocols;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.Media;
import opencode.ai.schema.Errors;

/**
 * Port of protocols/shared.ts ({@code export * as ProviderShared}). Shared helpers for protocol mappers.
 *
 * <p>Upstream values are Schema classes; here JSON objects are {@code Map<String, Object>} and arrays are
 * {@code List<Object>}. Effect-returning helpers use {@link Effect}. Functions that build an HTTP request return a
 * {@link JsonPostRequest} description instead of an {@code HttpClientRequest}, because the HTTP client lives in
 * route/executor (m10-ai-02).
 */
public final class Shared {
    private Shared() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    public static final int OPENAI_PROMPT_CACHE_KEY_MAX_LENGTH = 64;
    private static final double FAST_GZIP_THRESHOLD = 2 * 1024 * 1024;

    /** A billed amount in USD; a malformed or negative one decodes as absent. */
    static Double billedAmount(Object value) {
        if (!(value instanceof Number n)) return null;
        double v = n.doubleValue();
        return Double.isFinite(v) && v >= 0 ? v : null;
    }

    /** USD a host reported it charged, as {@code Usage.cost}. */
    public static Map<String, Object> charged(double usd) {
        var out = new LinkedHashMap<String, Object>();
        out.put("usd", usd);
        out.put("source", "provider");
        return out;
    }

    /**
     * Reads the endpoint's reported billing ({@code cost}) from a raw usage object, else GitHub Copilot's
     * {@code copilot_usage.total_nano_aiu} from the frames that carry it (billionths of an AI credit, $0.01 each).
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> reportedBilling(Object usage, Object... frames) {
        var out = new LinkedHashMap<String, Object>();
        if (usage instanceof Map<?, ?> u) {
            Double reported = billedAmount(u.get("cost"));
            if (reported != null) {
                out.put("cost", charged(reported));
                return out;
            }
        }
        for (Object frame : frames) {
            if (!(frame instanceof Map<?, ?> f) || !(f.get("copilot_usage") instanceof Map<?, ?> cu)) continue;
            if (!(cu.get("total_nano_aiu") instanceof Number nano) || !(nano.doubleValue() >= 0)) continue;
            out.put("cost", charged(nano.doubleValue() / 100_000_000_000d));
            return out;
        }
        return out;
    }

    /** The filter that blocked a response, from maps keyed by filter name (Azure, GitHub Copilot). */
    @SuppressWarnings("unchecked")
    public static String contentFilterCategory(Object... sources) {
        for (Object source : sources) {
            if (!(source instanceof Map<?, ?> map)) continue;
            for (var entry : map.entrySet()) {
                Object value = entry.getValue();
                boolean filtered = value instanceof Map<?, ?> v && v.containsKey("filtered")
                        ? Boolean.TRUE.equals(v.get("filtered"))
                        : isTruthy(value);
                if (filtered) return String.valueOf(entry.getKey());
            }
        }
        return null;
    }

    private static boolean isTruthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        if (value instanceof String s) return !s.isEmpty();
        return true;
    }

    /** Body-level {@code prompt_cache_key} is off when caching is disabled or the model rejects the field. */
    public static Boolean acceptsAffinity(Map<String, Object> model) {
        if (!(model.get("capabilities") instanceof Map<?, ?> caps) || !(caps.get("cache") instanceof Map<?, ?> cache)) {
            return null;
        }
        return cache.get("affinity") instanceof Boolean b ? b : null;
    }

    /** Whether the request carries {@code prompt_cache_key} in its body; Header-based affinity is unaffected. */
    public static boolean sendsPromptCacheKey(Map<String, Object> request, Map<String, Object> model) {
        return !"none".equals(request.get("cache")) && !Boolean.FALSE.equals(acceptsAffinity(model));
    }

    /** {@code prompt_cache_key} clamped to 64 code points (OpenAI, DeepSeek and Zai share the limit). */
    public static String promptCacheKey(Map<String, Object> request, Map<String, Object> model) {
        if (!sendsPromptCacheKey(request, model) || !(request.get("affinity") instanceof String affinity)) return null;
        int end = affinity.offsetByCodePoints(0, Math.min(affinity.codePointCount(0, affinity.length()),
                OPENAI_PROMPT_CACHE_KEY_MAX_LENGTH));
        return affinity.substring(0, end);
    }

    /** A streamed tool call accumulated across input deltas; {@code input} is the partial JSON text. */
    public record ToolAccumulator(String id, String name, String namespace, String input) {}

    /**
     * {@code Usage.totalTokens} policy shared by every route: a provider total wins, else input plus output when at
     * least one is known, else null (never a fabricated 0).
     */
    public static Integer totalTokens(Integer inputTokens, Integer outputTokens, Integer total) {
        if (total != null) return total;
        if (inputTokens == null && outputTokens == null) return null;
        return (inputTokens == null ? 0 : inputTokens) + (outputTokens == null ? 0 : outputTokens);
    }

    /** {@code total - subtrahend}, clamped at zero; null total stays null, null subtrahend leaves total unchanged. */
    public static Integer subtractTokens(Integer total, Integer subtrahend) {
        if (total == null) return null;
        if (subtrahend == null) return total;
        return Math.max(0, total - subtrahend);
    }

    /** An image, audio or video token meter from reported counts; a missing or zero count gets no meter. */
    public static Map<String, Object> tokenFlow(Integer input, Integer output) {
        Map<String, Object> inputMeter = meter(input);
        Map<String, Object> outputMeter = meter(output);
        if (inputMeter == null && outputMeter == null) return null;
        var out = new LinkedHashMap<String, Object>();
        out.put("input", inputMeter);
        out.put("output", outputMeter);
        return out;
    }

    private static Map<String, Object> meter(Integer tokens) {
        if (tokens == null || tokens <= 0) return null;
        return Map.of("tokens", tokens);
    }

    /** One modality's token count in a per-modality usage list. */
    public record ModalityTokens(String modality, Integer tokens) {}

    /** Image, audio and video token flows from per-modality counts, as Gemini and Interactions report them. */
    public static Map<String, Object> modalityUsage(List<ModalityTokens> input, List<ModalityTokens> output) {
        var out = new LinkedHashMap<String, Object>();
        for (String modality : List.of("image", "audio", "video")) {
            out.put(modality, tokenFlow(count(input, modality), count(output, modality)));
        }
        return out;
    }

    private static Integer count(List<ModalityTokens> counts, String modality) {
        if (counts == null) return 0;
        int sum = 0;
        for (ModalityTokens item : counts) {
            if (item.modality().toLowerCase(java.util.Locale.ROOT).equals(modality)) {
                sum += item.tokens() == null ? 0 : item.tokens();
            }
        }
        return sum;
    }

    /** The USD an xAI media endpoint reported as {@code cost_in_usd_ticks} (ten-billionths of a USD), or null. */
    public static Map<String, Object> xaiUsage(Object usage) {
        if (!(usage instanceof Map<?, ?> u)) return null;
        Double ticks = billedAmount(u.get("cost_in_usd_ticks"));
        if (ticks == null) return null;
        var out = new LinkedHashMap<String, Object>();
        out.put("cost", charged(ticks / 10_000_000_000d));
        return out;
    }

    /** Sum of optional counts; null only when every value is null, so no fabricated 0. */
    public static Integer sumTokens(Integer... values) {
        boolean any = false;
        int sum = 0;
        for (Integer value : values) {
            if (value != null) any = true;
            sum += value == null ? 0 : value;
        }
        return any ? sum : null;
    }

    /**
     * Caps an explicit thinking budget at half the output limit, so a budget near it leaves room for the answer. Smaller
     * budgets, special values such as -1 and 0, and requests without an output limit pass through unchanged.
     */
    public static int fitThinkingBudget(int budget, Integer maxTokens, int minimum) {
        if (maxTokens == null || budget <= maxTokens / 2.0) return budget;
        return Math.max(minimum, maxTokens / 2);
    }

    public static int fitThinkingBudget(int budget, Integer maxTokens) {
        return fitThinkingBudget(budget, maxTokens, 1);
    }

    /** A provider-output failure for a route. */
    public static AIError eventError(String route, String message, String body, Object cause) {
        return new AIError(new Errors.InvalidProviderOutputError(message, body, null, throwable(cause), null, route));
    }

    /** Parse a JSON string, failing with {@link #eventError} that carries the input as the body. */
    public static Effect<Object, AIError> parseJson(String route, String input, String message) {
        return Effect.tryCatch(
                () -> JSON.readValue(input, Object.class),
                cause -> eventError(route, message, input, cause));
    }

    /** Join the text of a list of parts with newlines. */
    public static String joinText(List<String> texts) {
        return String.join("\n", texts);
    }

    private static String escapeSystemUpdateText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Stable fallback for chronological system updates on routes that lack a privileged role: visibly lower-authority
     * user text that keeps its temporal position, XML-escaped so it cannot close the wrapper.
     */
    public static String wrapSystemUpdate(List<String> texts) {
        return "<system-update>\n" + escapeSystemUpdateText(joinText(texts)) + "\n</system-update>";
    }

    /** Text-only content of a system message; any other part fails as unsupported. */
    @SuppressWarnings("unchecked")
    public static Effect<List<Map<String, Object>>, AIError> systemUpdateText(String route, Map<String, Object> message) {
        var content = new ArrayList<Map<String, Object>>();
        for (Object part : (List<Object>) message.get("content")) {
            Map<String, Object> p = (Map<String, Object>) part;
            if (!supportsContent(p, "text")) return Effect.fail(unsupportedContent(route, "system", List.of("text")));
            content.add(p);
        }
        return Effect.succeed(content);
    }

    /** Lower an unsupported privileged update into visible, in-order user text. */
    public static Effect<Map<String, Object>, AIError> wrappedSystemUpdate(String route, Map<String, Object> message) {
        return systemUpdateText(route, message).map(content -> {
            var texts = new ArrayList<String>();
            for (Map<String, Object> part : content) texts.add(String.valueOf(part.get("text")));
            var out = new LinkedHashMap<String, Object>();
            out.put("type", "text");
            out.put("text", wrapSystemUpdate(texts));
            out.put("cache", content.isEmpty() ? null : content.get(content.size() - 1).get("cache"));
            return out;
        });
    }

    /** Parse a streamed tool call's JSON input; an empty string is {@code "{}"} (zero-argument tools). */
    public static Effect<Object, AIError> parseToolInput(String route, String name, String raw) {
        String input = raw == null || raw.isEmpty() ? "{}" : raw;
        return parseJson(route, input, "Invalid JSON input for " + route + " tool call " + name);
    }

    /** Inline view of an asset, or a typed InvalidRequest for routes that cannot fetch URLs or dereference refs. */
    public static Effect<Media.Inline, AIError> requireInlineMedia(String route, Media.Asset asset) {
        Media.Inline inline = asset.inline();
        return inline != null ? Effect.succeed(inline) : Effect.fail(inlineRequired(route, asset));
    }

    public static AIError inlineRequired(String route, Media.Asset asset) {
        return invalidRequest(route + " requires inline media (bytes or base64); " + asset.source().type()
                + " sources must be materialized first");
    }

    /** The remote URL of a {@code url} asset, for protocols that accept http(s) references natively. */
    public static String mediaUrl(Media.Asset asset) {
        return asset.source() instanceof Media.UrlSource u ? u.url() : null;
    }

    /** A provider-addressable reference: a data URL, a URL, or this provider's own file id. */
    public record MediaReference(String type, String value) {}

    /**
     * The one string a provider can address an asset by. Other providers' refs are never forwarded and fail typed;
     * a null {@code provider} means the API has no file handles at all.
     */
    public static Effect<MediaReference, AIError> mediaReference(Media.Asset asset, String provider, String label) {
        Media.Inline inline = asset.inline();
        if (inline != null) return Effect.succeed(new MediaReference("dataUrl", inline.dataUrl()));
        String url = mediaUrl(asset);
        if (url != null) return Effect.succeed(new MediaReference("url", url));
        if (provider != null && asset.source() instanceof Media.RefSource r && provider.equals(r.provider())) {
            return Effect.succeed(new MediaReference("ref", r.id()));
        }
        String accepted = provider == null ? "" : ", and " + provider + " references";
        String got = asset.source() instanceof Media.RefSource r ? "; got " + r.provider() + ":" + r.id() : "";
        return Effect.fail(invalidRequest(label + " accepts inline bytes, data URLs, http(s) URLs" + accepted + got));
    }

    /**
     * Lift a tool-result file into a media part. A data URL, a URI, or raw base64 in {@code uri}; the declared
     * {@code mime} wins over any data-URL prefix so tool authors control the type the model sees.
     */
    public static Map<String, Object> toolFileMedia(String uri, String mime, String name) {
        Media.Asset parsed = Media.parseDataUrl(uri, null);
        Media.Asset asset = parsed != null
                ? Media.from(withMediaType(parsed.source(), mime), null)
                : uri.contains("://") ? Media.url(uri, mime, null) : Media.base64(uri, mime, null);
        var out = new LinkedHashMap<String, Object>();
        out.put("type", "media");
        out.put("media", asset);
        out.put("filename", name);
        return out;
    }

    private static Media.Source withMediaType(Media.Source source, String mediaType) {
        return switch (source) {
            case Media.BytesSource b -> new Media.BytesSource(b.data(), mediaType);
            case Media.Base64Source b -> new Media.Base64Source(b.data(), mediaType);
            case Media.UrlSource u -> new Media.UrlSource(u.url(), mediaType, u.expiresAt());
            case Media.RefSource r -> new Media.RefSource(r.provider(), r.id(), mediaType);
        };
    }

    /** Text of a tool result: text as is, structured error values as JSON, other values as JSON. */
    public static String toolResultText(Map<String, Object> result) {
        Object value = result.get("value");
        String type = String.valueOf(result.get("type"));
        if (type.equals("text")) return String.valueOf(value);
        if (type.equals("error")) {
            if (value instanceof Map<?, ?> || value instanceof List<?>) return encodeJson(value);
            return String.valueOf(value);
        }
        return encodeJson(value);
    }

    /** The message of an error value, for stream failures that may carry any value. */
    public static String errorText(Object error) {
        if (error instanceof Throwable t) return t.getMessage();
        if (error instanceof String s) return s;
        if (error instanceof Number || error instanceof Boolean) return String.valueOf(error);
        if (error == null) return "null";
        return "Unknown stream error";
    }

    /** The failure cause as a Throwable, for reasons that carry one; other values are dropped. */
    static Throwable throwable(Object value) {
        return value instanceof Throwable t ? t : null;
    }

    /** Canonical invalid-request constructor shared by protocol lowering. */
    public static AIError invalidRequest(String message) {
        return invalidRequest(message, null);
    }

    public static AIError invalidRequest(String message, Object cause) {
        return new AIError(new Errors.InvalidRequestError(message, null, null, throwable(cause), null, null));
    }

    /**
     * Canonical constructor for operations the selected route does not implement; prefer it over
     * {@link #invalidRequest} when the failure is a missing capability rather than malformed input.
     */
    public static AIError unsupportedOperation(String operation, String message, String provider, String route, Object cause) {
        return new AIError(new Errors.UnsupportedOperationError(message, null, null, throwable(cause), operation, provider, route));
    }

    /**
     * Match a tool choice ({@code type}: auto, none, required, or tool with a name) against its cases.
     */
    @SuppressWarnings("unchecked")
    public static <R> R matchToolChoice(
            Map<String, Object> toolChoice,
            Supplier<R> auto,
            Supplier<R> none,
            Supplier<R> required,
            Function<String, R> tool) {
        String type = String.valueOf(toolChoice.get("type"));
        return switch (type) {
            case "auto" -> auto.get();
            case "none" -> none.get();
            case "required" -> required.get();
            default -> tool.apply(String.valueOf(toolChoice.get("name")));
        };
    }

    /** Whether a content part has one of the given types. */
    public static boolean supportsContent(Map<String, Object> part, String... types) {
        String type = String.valueOf(part.get("type"));
        for (String t : types) if (t.equals(type)) return true;
        return false;
    }

    private static String formatContentTypes(List<String> types) {
        if (types.size() <= 1) return types.isEmpty() ? "" : types.get(0);
        if (types.size() == 2) return types.get(0) + " and " + types.get(1);
        return String.join(", ", types.subList(0, types.size() - 1)) + ", and " + types.get(types.size() - 1);
    }

    public static AIError unsupportedContent(String route, String role, List<String> types) {
        return invalidRequest(route + " " + role + " messages only support " + formatContentTypes(types) + " content for now");
    }

    /** Build a validate step from a decoder: any decode failure becomes an InvalidRequest carrying its message. */
    public static <A, I, E extends Throwable> Function<I, Effect<A, AIError>> validateWith(
            Function<I, Effect<A, E>> decode) {
        return payload -> decode.apply(payload).mapError(error -> invalidRequest(error.getMessage(), error));
    }

    /** A JSON POST as data: the URL, the headers with {@code content-type} set, and the body bytes. */
    public record JsonPostRequest(String method, String url, Map<String, String> headers, byte[] body) {}

    /** Input for {@link #jsonPost}: the body is already encoded JSON text. */
    public record JsonPostInput(String url, String body, Map<String, String> headers, String encoding) {}

    /**
     * An HTTP POST with a JSON body. Sets {@code content-type: application/json} after caller headers. A {@code zstd}
     * or {@code gzip} encoding compresses the body and sets {@code content-encoding}; it falls back to plain JSON
     * when the runtime cannot compress.
     */
    public static JsonPostRequest jsonPost(JsonPostInput input) {
        var headers = new LinkedHashMap<String, String>();
        if (input.headers() != null) headers.putAll(input.headers());
        headers.put("content-type", "application/json");
        byte[] plain = input.body().getBytes(StandardCharsets.UTF_8);
        byte[] compressed = compressBody(input.body(), input.encoding());
        if (compressed == null) return new JsonPostRequest("POST", input.url(), headers, plain);
        headers.put("content-encoding", input.encoding());
        return new JsonPostRequest("POST", input.url(), headers, compressed);
    }

    private static byte[] gzip(String text) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var gz = new GZIPOutputStream(bytes)) {
                gz.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return bytes.toByteArray();
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /**
     * Compressed body bytes, or null for no encoding. Compression is an optimization: a failure, or an encoding this
     * runtime lacks (zstd on the JVM), sends plain JSON instead.
     */
    static byte[] compressBody(String text, String encoding) {
        if (encoding == null || encoding.equals("none")) return null;
        if (encoding.equals("gzip")) return gzip(text);
        return null;
    }

    /** The model's base URL when its API carries a string one. */
    @SuppressWarnings("unchecked")
    public static String baseURL(Map<String, Object> model) {
        if (!(model.get("api") instanceof Map<?, ?> api)) return null;
        return api.get("baseURL") instanceof String url ? url : null;
    }

    /** JSON text of a value, used where protocols serialize request or response parts. */
    public static String encodeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("value is not JSON-encodable", e);
        }
    }

    /** Decoded JSON value of a string. */
    public static Object decodeJson(String input) {
        try {
            return JSON.readValue(input, Object.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid JSON", e);
        }
    }

    /** Optional value view, kept for protocol code that branches on absence. */
    public static <T> Optional<T> optional(T value) {
        return Optional.ofNullable(value);
    }
}
