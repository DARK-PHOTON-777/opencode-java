package opencode.ai.schema;

import effect4j.Schema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Upstream {@code ai/src/schema/options.ts}.
 *
 * Schema values map to {@code Schema<?>} constants or Java types; TS {@code type X = ...} aliases become Java types
 * named the same. {@code Schema.Record(String, Unknown)} is {@code Map<String,Object>}. Numbers are {@code Double}.
 * {@code undefined} is {@code null}. Optional-key statics like {@code Object.hasOwn} are the caller's concern.
 * {@code LanguageModel} / {@code LanguageModelNativeOptions} refer to the sibling {@code opencode.ai.Model} record
 * (kind, id, provider, api, auth, options, capabilities, compatibility, limits, cost, modalities), not yet on disk.
 */
public final class Options {
    private Options() {}

    /** {@code JsonSchema = Record(String, Unknown)}. */
    public static final Schema<Object> JsonSchema = Schema.<Object>unknown().annotate("identifier", "JsonSchema");

    /** Merge JSON records deeply; undefined items are skipped. Returns {@code null} when empty. */
    public static Map<String, Object> mergeJsonRecords(Map<String, Object>... items) {
        List<Map<String, Object>> defined = new ArrayList<>();
        for (Map<String, Object> item : items) if (item != null) defined.add(item);
        if (defined.isEmpty()) return null;
        if (defined.size() == 1 && defined.get(0).values().stream().allMatch(Objects::nonNull)) return defined.get(0);
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map<String, Object> item : defined) {
            for (Map.Entry<String, Object> entry : item.entrySet()) {
                if (entry.getValue() == null) continue;
                Object before = result.get(entry.getKey());
                result.put(entry.getKey(), isRecord(before) && isRecord(entry.getValue())
                        ? mergeJsonRecords(asRecord(before), asRecord(entry.getValue()))
                        : entry.getValue());
            }
        }
        return result.isEmpty() ? null : result;
    }

    private static boolean isRecord(Object value) {
        return value instanceof Map<?, ?>;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asRecord(Object value) {
        return (Map<String, Object>) value;
    }

    /** Merge string records; later items win per key. Returns {@code null} when empty. */
    @SafeVarargs
    private static Map<String, String> mergeStringRecords(Map<String, String>... items) {
        List<Map<String, String>> defined = new ArrayList<>();
        for (Map<String, String> item : items) if (item != null) defined.add(item);
        if (defined.isEmpty()) return null;
        if (defined.size() == 1) return defined.get(0);
        Map<String, String> result = new LinkedHashMap<>();
        for (Map<String, String> item : defined)
            for (Map.Entry<String, String> entry : item.entrySet())
                if (entry.getValue() != null) result.put(entry.getKey(), entry.getValue());
        return result.isEmpty() ? null : result;
    }

    /** {@code NativeOptions = Record(String, Unknown)}. */
    public static final Schema<Object> NativeOptionsSchema = Schema.<Object>unknown().annotate("identifier", "NativeOptions");

    /** {@code NativeMetadata = Record(String, Record(String, Unknown))}. */
    public static final Schema<Object> NativeMetadataSchema = Schema.<Object>unknown().annotate("identifier", "AI.NativeMetadata");

    public static Map<String, Object> mergeNativeOptions(Map<String, Object>... items) {
        return mergeJsonRecords(items);
    }

    /** Milliseconds for an HTTP timeout (a positive number), or {@code Boolean.FALSE} to disable it. */
    public static final Schema<Object> HttpTimeout = Schema.<Object>unknown().annotate("identifier", "HttpTimeout");

    /** Applied to {@code timeout.headers} when a request leaves it unset. */
    public static final double DEFAULT_HTTP_TIMEOUT_MS = 300_000;

    /** Applied to {@code timeout.chunk} when a request leaves it unset (DeepSeek asks for at least 15 minutes). */
    public static final double DEFAULT_CHUNK_TIMEOUT_MS = 900_000;

    /** {@code Content-Encoding} for JSON request bodies; {@code none} sends plain JSON. */
    public static final Schema<Object> RequestEncoding = Schema.literals(List.of("zstd", "gzip", "none"));

    /** PEM client certificate and private key, with the passphrase of an encrypted key. */
    public record ClientTls(String cert, String key, String passphrase) {}

    /** Per-phase time limits in milliseconds. A {@code null} field is unset; a {@code Boolean.FALSE} value disables it. */
    public record TimeoutConfig(Object total, Object headers, Object chunk) {}

    /** Milliseconds for the whole request, {@code false} to disable it, or per-phase limits: a number, Boolean or TimeoutConfig. */
    public static final Schema<Object> RequestTimeout = Schema.<Object>unknown().annotate("identifier", "RequestTimeout");

    /** HTTP settings shared by requests, models and routes. */
    public record HttpOptions(
            Map<String, String> headers,
            Object timeout,
            Map<String, String> query,
            Map<String, Object> body,
            String encoding,
            ClientTls tls) {}

    /** HTTP settings for one request. {@code fetch} sends the call through a caller-supplied fetch-like function. */
    public record RequestHttpOptions(
            Map<String, String> headers,
            Object timeout,
            Map<String, String> query,
            Map<String, Object> body,
            String encoding,
            ClientTls tls,
            Object fetch) {}

    /** Transport settings shared by requests, models and routes. */
    public record TransportOptions(HttpOptions http) {}

    /**
     * The fields every request shares, whatever its modality. {@code apiKey} is a String or an {@code effect4j Redacted}
     * secret (see sibling {@code opencode.ai.Secret}).
     */
    public record BaseRequest<M, O>(M model, O native_, RequestHttpOptions http, Object apiKey) {}

    /** Normalizes a timeout to its per-phase form: a plain value becomes {@code total}. */
    public static TimeoutConfig timeoutConfig(Object timeout) {
        if (timeout instanceof TimeoutConfig config) return config;
        return new TimeoutConfig(timeout, null, null);
    }

    private static Object last(List<?> values) {
        for (int i = values.size() - 1; i >= 0; i--) if (values.get(i) != null) return values.get(i);
        return null;
    }

    private static boolean anyDefined(Object... values) {
        for (Object value : values) if (value != null) return true;
        return false;
    }

    /** Merge transport settings; later items win, headers, query and body merge by key. */
    public static TransportOptions mergeTransport(TransportOptions... items) {
        List<HttpOptions> http = new ArrayList<>();
        for (TransportOptions item : items) http.add(item == null ? null : item.http());
        List<TimeoutConfig> timeouts = new ArrayList<>();
        for (HttpOptions item : http) timeouts.add(timeoutConfig(item == null ? null : item.timeout()));
        List<Object> totals = new ArrayList<>(), headers = new ArrayList<>(), chunks = new ArrayList<>(),
                encodings = new ArrayList<>(), tlss = new ArrayList<>();
        for (TimeoutConfig t : timeouts) {
            totals.add(t.total());
            headers.add(t.headers());
            chunks.add(t.chunk());
        }
        List<Map<String, String>> headerMaps = new ArrayList<>(), queryMaps = new ArrayList<>();
        List<Map<String, Object>> bodies = new ArrayList<>();
        for (HttpOptions item : http) {
            headerMaps.add(item == null ? null : item.headers());
            queryMaps.add(item == null ? null : item.query());
            bodies.add(item == null ? null : item.body());
            encodings.add(item == null ? null : item.encoding());
            tlss.add(item == null ? null : item.tls());
        }
        TimeoutConfig timeout = new TimeoutConfig(last(totals), last(headers), last(chunks));
        Map<String, String> h = mergeStringRecords(headerMaps.toArray(new Map[0]));
        Map<String, String> q = mergeStringRecords(queryMaps.toArray(new Map[0]));
        Map<String, Object> b = mergeJsonRecords(bodies.toArray(new Map[0]));
        HttpOptions merged = anyDefined(h, timeout.total(), timeout.headers(), timeout.chunk(), q, b,
                last(encodings), last(tlss))
                ? new HttpOptions(h, anyDefined(timeout.total(), timeout.headers(), timeout.chunk()) ? timeout : null,
                        q, b, (String) last(encodings), (ClientTls) last(tlss))
                : null;
        return new TransportOptions(merged);
    }

    /** Portable sampling knobs, set at the top level of text requests, model defaults and route defaults. */
    public record GenerationOptionsFields(
            Double maxTokens,
            Double temperature,
            Double topP,
            Double topK,
            Double frequencyPenalty,
            Double presencePenalty,
            Double seed,
            List<String> stop) {}

    /** Pick the generation knobs out of each item; later items win per knob. */
    public static GenerationOptionsFields mergeGeneration(GenerationOptionsFields... items) {
        return new GenerationOptionsFields(
                lastNum(items, 0), lastNum(items, 1), lastNum(items, 2), lastNum(items, 3),
                lastNum(items, 4), lastNum(items, 5), lastNum(items, 6), lastStop(items));
    }

    private static Double lastNum(GenerationOptionsFields[] items, int knob) {
        for (int i = items.length - 1; i >= 0; i--) {
            GenerationOptionsFields f = items[i];
            if (f == null) continue;
            Double v = switch (knob) {
                case 0 -> f.maxTokens();
                case 1 -> f.temperature();
                case 2 -> f.topP();
                case 3 -> f.topK();
                case 4 -> f.frequencyPenalty();
                case 5 -> f.presencePenalty();
                default -> f.seed();
            };
            if (v != null) return v;
        }
        return null;
    }

    private static List<String> lastStop(GenerationOptionsFields[] items) {
        for (int i = items.length - 1; i >= 0; i--) if (items[i] != null && items[i].stop() != null) return items[i].stop();
        return null;
    }

    /** Request options a model applies under each request: the same keys as a request, and the request wins. */
    public record RequestOptions(
            Map<String, String> headers,
            Object timeout,
            Map<String, String> query,
            Map<String, Object> body,
            String encoding,
            ClientTls tls,
            Double maxTokens,
            Double temperature,
            Double topP,
            Double topK,
            Double frequencyPenalty,
            Double presencePenalty,
            Double seed,
            List<String> stop,
            Map<String, Object> native_) {}

    /** Merge model options; later items win per key. Empty results are {@code null}. */
    public static RequestOptions mergeRequestOptions(RequestOptions... items) {
        TransportOptions transport = mergeTransport(transportOf(items));
        GenerationOptionsFields gen = mergeGeneration(generationOf(items));
        Map<String, Object> nativeMerged = mergeNativeOptions(nativesOf(items));
        HttpOptions http = transport.http();
        RequestOptions merged = new RequestOptions(
                http == null ? null : http.headers(),
                http == null ? null : http.timeout(),
                http == null ? null : http.query(),
                http == null ? null : http.body(),
                http == null ? null : http.encoding(),
                http == null ? null : http.tls(),
                gen.maxTokens(), gen.temperature(), gen.topP(), gen.topK(), gen.frequencyPenalty(),
                gen.presencePenalty(), gen.seed(), gen.stop(), nativeMerged);
        boolean any = false;
        for (Object v : new Object[] {merged.headers(), merged.timeout(), merged.query(), merged.body(), merged.encoding(),
                merged.tls(), merged.maxTokens(), merged.temperature(), merged.topP(), merged.topK(),
                merged.frequencyPenalty(), merged.presencePenalty(), merged.seed(), merged.stop(), merged.native_()})
            if (v != null) any = true;
        return any ? merged : null;
    }

    private static TransportOptions[] transportOf(RequestOptions[] items) {
        TransportOptions[] out = new TransportOptions[items.length];
        for (int i = 0; i < items.length; i++) {
            RequestOptions r = items[i];
            out[i] = r == null ? null : new TransportOptions(new HttpOptions(r.headers(), r.timeout(), r.query(), r.body(),
                    r.encoding(), r.tls()));
        }
        return out;
    }

    private static GenerationOptionsFields[] generationOf(RequestOptions[] items) {
        GenerationOptionsFields[] out = new GenerationOptionsFields[items.length];
        for (int i = 0; i < items.length; i++) {
            RequestOptions r = items[i];
            out[i] = r == null ? null : new GenerationOptionsFields(r.maxTokens(), r.temperature(), r.topP(), r.topK(),
                    r.frequencyPenalty(), r.presencePenalty(), r.seed(), r.stop());
        }
        return out;
    }

    private static Map<String, Object>[] nativesOf(RequestOptions[] items) {
        @SuppressWarnings("unchecked")
        Map<String, Object>[] out = new Map[items.length];
        for (int i = 0; i < items.length; i++) out[i] = items[i] == null ? null : items[i].native_();
        return out;
    }

    // OpenString<Known> (upstream) is a plain String in Java; known values are documented on each use.

    public static final List<String> ReasoningEfforts = List.of("none", "minimal", "low", "medium", "high", "xhigh", "max");

    /** Reasoning effort: a known value from {@link #ReasoningEfforts}, or any string. */
    public static final Schema<String> ReasoningEffort = Schema.<String>string().annotate("title", "ReasoningEffort");

    /** Tool schema sanitizer for a model family. {@code none} opts out. */
    public static final Schema<Object> LanguageModelSanitizerCompatibility = Schema.literals(List.of("gemini", "moonshot", "none"));

    public static final Schema<Object> LanguageModelMaxTokensFieldCompatibility =
            Schema.literals(List.of("max_completion_tokens", "max_tokens"));

    public static final Schema<Object> LanguageModelCacheFormatCompatibility = Schema.literals(List.of("anthropic", "alibaba"));

    /** Model/upstream compatibility metadata; {@code null} fields are unset. */
    public record LanguageModelCompatibility(
            String sanitizer,
            String reasoningField,
            Boolean requireReasoning,
            String maxTokensField,
            Boolean requireFinishReason,
            Boolean requireAssistantAfterTool,
            Boolean requireAssistantContent,
            String cacheFormat,
            Boolean zaiToolStream,
            Boolean requireSignature,
            Boolean supportsThinkingBlockBinding) {

        /** Normalize model/upstream compatibility metadata without projecting requests. */
        public static LanguageModelCompatibility make(LanguageModelCompatibility input) {
            return input;
        }
    }

    /**
     * What the model accepts on its API: models.dev v2 {@code capabilities} in camelCase, with the API's overrides
     * merged in. Unset fields keep the protocol default.
     */
    public record Capabilities(
            ToolsCapability tools,
            ReasoningCapability reasoning,
            Object cache,
            Boolean structuredOutput,
            Boolean temperature,
            Boolean topP,
            Boolean topK,
            Boolean systemUpdates,
            Boolean store,
            Boolean streamUsage,
            List<String> serviceTier) {

        public record ToolsCapability(
                Boolean supported,
                Boolean strict,
                List<String> choice,
                Boolean search,
                List<String> freeform,
                List<String> updates) {}

        public record ReasoningCapability(
                Boolean supported,
                Object defaultValue,
                Boolean toggle,
                List<String> effort,
                Map<String, Double> budget,
                Boolean updates) {}

        /** Cache capability: {@code false} or a record (implicit, affinity, explicit). */
        public record CacheCapability(Object implicit, Boolean affinity, Object explicit) {}
    }

    /**
     * Capability layers merged in order: a later layer's fields replace an earlier one's, one level deep (the fields of a
     * nested record such as {@code tools} merge key by key). Returns {@code null} when no layer is defined.
     */
    public static Capabilities mergeCapabilities(Capabilities... layers) {
        List<Capabilities> defined = new ArrayList<>();
        for (Capabilities layer : layers) if (layer != null) defined.add(layer);
        if (defined.isEmpty()) return null;
        Capabilities merged = new Capabilities(null, null, null, null, null, null, null, null, null, null, null);
        for (Capabilities layer : defined) {
            merged = new Capabilities(
                    mergeTools(merged.tools(), layer.tools()),
                    mergeReasoning(merged.reasoning(), layer.reasoning()),
                    layer.cache() != null ? layer.cache() : merged.cache(),
                    pick(merged.structuredOutput(), layer.structuredOutput()),
                    pick(merged.temperature(), layer.temperature()),
                    pick(merged.topP(), layer.topP()),
                    pick(merged.topK(), layer.topK()),
                    pick(merged.systemUpdates(), layer.systemUpdates()),
                    pick(merged.store(), layer.store()),
                    pick(merged.streamUsage(), layer.streamUsage()),
                    layer.serviceTier() != null ? layer.serviceTier() : merged.serviceTier());
        }
        return merged;
    }

    private static <A> A pick(A before, A after) {
        return after != null ? after : before;
    }

    private static Capabilities.ToolsCapability mergeTools(Capabilities.ToolsCapability before, Capabilities.ToolsCapability after) {
        if (before == null) return after;
        if (after == null) return before;
        return new Capabilities.ToolsCapability(pick(before.supported(), after.supported()), pick(before.strict(), after.strict()),
                pick(before.choice(), after.choice()), pick(before.search(), after.search()),
                pick(before.freeform(), after.freeform()), pick(before.updates(), after.updates()));
    }

    private static Capabilities.ReasoningCapability mergeReasoning(Capabilities.ReasoningCapability before,
            Capabilities.ReasoningCapability after) {
        if (before == null) return after;
        if (after == null) return before;
        return new Capabilities.ReasoningCapability(pick(before.supported(), after.supported()),
                pick(before.defaultValue(), after.defaultValue()), pick(before.toggle(), after.toggle()),
                pick(before.effort(), after.effort()), pick(before.budget(), after.budget()), pick(before.updates(), after.updates()));
    }

    /** A model's token limits. */
    public record Limits(Double context, Double input, Double output) {}

    /** Cost: models.dev v2 {@code cost} in camelCase; prices are USD per million units. */
    public record Cost(
            ModalityCost text,
            ModalityCost image,
            ModalityCost audio,
            ModalityCost video,
            Map<String, Object> webSearch,
            List<Map<String, Object>> multipliers) {}

    public record ModalityCost(Map<String, Object> input, Map<String, Object> output) {}

    // Type aliases kept as plain values in Java:
    //   CostFactor    = Number | Map<String, CostFactor>        (a factor for every price, or one per modality or price)
    //   CostCondition = Map with one of equals/in/gt/gte/lt/lte/minItems
    //   CostWhen      = Map of condition keys plus all/any/not (each a CostWhen or list of them)

    /** What a model takes and returns: {@code text}, a media kind, or a MIME type. */
    public record Modalities(List<String> input, List<String> output) {}

    /** Provider cache lifetime such as "5m", "30m", "1h" or "24h". */
    public static final Pattern CACHE_TTL_PATTERN = Pattern.compile("^\\d+(ms|s|m|h|d)$");

    public static final Schema<Object> CacheTTL = Schema.<Object>unknown()
            .annotate("identifier", "CacheTTL");

    /** Prompt-cache hint on a content part or tool. */
    public record CacheHint(String type, String ttl) {
        public CacheHint {
            if (!type.equals("ephemeral") && !type.equals("persistent"))
                throw new IllegalArgumentException("CacheHint.type must be ephemeral or persistent");
            if (ttl != null && !CACHE_TTL_PATTERN.matcher(ttl).matches())
                throw new IllegalArgumentException("Invalid CacheTTL: " + ttl);
        }
    }

    /**
     * Auto-placement policy for prompt caching: a mode string ({@code "auto"}, {@code "none"}) or a
     * {@link CachePolicyObject}. Object form: a key that is set replaces that placement; {@code false} turns it off.
     */
    public record CachePolicyObject(
            Boolean tools,
            Boolean system,
            Object messages,
            String ttl) {}

    /** {@code CachePolicy}: {@code "auto"}, {@code "none"} or a {@link CachePolicyObject}. */
    public static final Schema<Object> CachePolicy = Schema.<Object>unknown().annotate("identifier", "CachePolicy");
}
