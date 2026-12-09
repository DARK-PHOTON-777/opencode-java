package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/open-responses-options.ts (`export * as OpenResponsesOptions`).
//
// Malformed options are dropped one at a time so a bad `topLogprobs` cannot discard `store` or `reasoningEffort`.
// Upstream builds this with `Schema.Struct` + `lenient(...)`; the Java port decodes each field on its own and maps a
// failure to an absent (null) field, which is the same observable behaviour.

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Messages.LLMRequest;

public final class OpenResponsesOptions {
    private OpenResponsesOptions() {}

    public static final List<String> TEXT_VERBOSITIES = List.of("low", "medium", "high");

    public static final List<String> RESPONSE_INCLUDABLES = List.of(
            "file_search_call.results",
            "web_search_call.results",
            "web_search_call.action.sources",
            "message.input_image.image_url",
            "computer_call_output.output.image_url",
            "code_interpreter_call.outputs",
            "reasoning.encrypted_content",
            "message.output_text.logprobs");

    public static final List<String> SERVICE_TIERS = List.of("auto", "default", "flex", "priority");

    public static final List<String> TRUNCATIONS = List.of("auto", "disabled");

    /** Upstream `ReasoningEffort` literals (schema/index). */
    public static final List<String> REASONING_EFFORTS = opencode.ai.schema.Options.ReasoningEfforts;

    /** `allowedTools`; `mode` is null when absent. */
    public record AllowedTools(List<String> toolNames, String mode) {}

    /** `streamOptions`; `includeObfuscation` is null when absent. */
    public record StreamOptions(Boolean includeObfuscation) {}

    /**
     * Decoded options. Every field is null when absent or malformed. `resolve` returns a value whose `allowedTools`
     * (when set) has a non-null `mode`.
     */
    public record Options(
            Boolean store,
            Map<String, String> metadata,
            String safetyIdentifier,
            StreamOptions streamOptions,
            Long topLogprobs,
            String reasoningEffort,
            String reasoningSummary,
            List<String> include,
            String textVerbosity,
            String serviceTier,
            String truncation,
            AllowedTools allowedTools,
            Long maxToolCalls,
            Boolean parallelToolCalls) {}

    /** Upstream `Resolved`: the same shape as {@link Options}, with `allowedTools.mode` always set when present. */
    public record Resolved(
            Boolean store,
            Map<String, String> metadata,
            String safetyIdentifier,
            StreamOptions streamOptions,
            Long topLogprobs,
            String reasoningEffort,
            String reasoningSummary,
            List<String> include,
            String textVerbosity,
            String serviceTier,
            String truncation,
            AllowedTools allowedTools,
            Long maxToolCalls,
            Boolean parallelToolCalls) {}

    /** Thrown by a field decoder for a value that does not match the field's schema. */
    private static final class Bad extends RuntimeException {
        Bad() {
            super(null, null, false, false);
        }
    }

    private static Object requireKey(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) throw new Bad();
        return value;
    }

    private static String asString(Object value) {
        if (value instanceof String s) return s;
        throw new Bad();
    }

    private static Boolean asBoolean(Object value) {
        if (value instanceof Boolean b) return b;
        throw new Bad();
    }

    /** Schema.Int: a JSON number with no fractional part. */
    private static Long asInt(Object value) {
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte)
            return ((Number) value).longValue();
        if (value instanceof Double d && Double.isFinite(d) && d == Math.floor(d)) return d.longValue();
        if (value instanceof Float f && Float.isFinite(f) && f == Math.floor(f)) return f.longValue();
        throw new Bad();
    }

    private static <T> T lenient(Object raw, Decoder<T> decoder) {
        if (raw == null) return null;
        try {
            return decoder.decode(raw);
        } catch (Bad | ClassCastException ex) {
            return null;
        }
    }

    @FunctionalInterface
    private interface Decoder<T> {
        T decode(Object value);
    }

    private static String literal(Object value, List<String> literals) {
        String s = asString(value);
        if (!literals.contains(s)) throw new Bad();
        return s;
    }

    /** Schema.Literals: any one of the literals, otherwise a decoding failure. */
    private static String decodeLiteral(Object raw, List<String> literals) {
        return lenient(raw, value -> literal(value, literals));
    }

    private static Map<String, String> decodeMetadata(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new Bad();
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) out.put(asString(e.getKey()), asString(e.getValue()));
        return out;
    }

    private static StreamOptions decodeStreamOptions(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new Bad();
        Object obfuscation = map.get("includeObfuscation");
        return new StreamOptions(obfuscation == null ? null : asBoolean(obfuscation));
    }

    private static List<String> decodeStringList(Object value) {
        if (!(value instanceof List<?> list)) throw new Bad();
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) out.add(asString(item));
        return out;
    }

    private static AllowedTools decodeAllowedTools(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new Bad();
        List<String> toolNames = decodeStringList(requireKey(map, "toolNames"));
        Object mode = map.get("mode");
        return new AllowedTools(toolNames, mode == null ? null
                : literal(mode, List.of("auto", "none", "required")));
    }

    /** Decode the request's native options field by field. */
    public static Options decode(Map<String, Object> native_) {
        Map<String, Object> input = native_ == null ? Map.of() : native_;
        return new Options(
                lenient(input.get("store"), OpenResponsesOptions::asBoolean),
                lenient(input.get("metadata"), OpenResponsesOptions::decodeMetadata),
                lenient(input.get("safetyIdentifier"), OpenResponsesOptions::asString),
                lenient(input.get("streamOptions"), OpenResponsesOptions::decodeStreamOptions),
                lenient(input.get("topLogprobs"), value -> {
                    Long n = asInt(value);
                    if (n < 0 || n > 20) throw new Bad();
                    return n;
                }),
                lenient(input.get("reasoningEffort"), value -> literal(value, REASONING_EFFORTS)),
                decodeLiteral(input.get("reasoningSummary"), List.of("auto", "concise", "detailed")),
                lenient(input.get("include"), OpenResponsesOptions::decodeStringList),
                lenient(input.get("textVerbosity"), OpenResponsesOptions::asString),
                lenient(input.get("serviceTier"), OpenResponsesOptions::asString),
                decodeLiteral(input.get("truncation"), TRUNCATIONS),
                lenient(input.get("allowedTools"), OpenResponsesOptions::decodeAllowedTools),
                lenient(input.get("maxToolCalls"), OpenResponsesOptions::asInt),
                lenient(input.get("parallelToolCalls"), OpenResponsesOptions::asBoolean));
    }

    /** Resolve the request's native options: empty include becomes null, and allowedTools gets a mode. */
    @SuppressWarnings("unchecked")
    public static Resolved resolve(LLMRequest request) {
        // The request's native options bag (NativeOptions: string-keyed JSON). Messages.LLMRequest types it as
        // NativeMetadata, a sibling mismatch noted in the status file.
        Options input = decode((Map<String, Object>) (Map<?, ?>) request.native_());
        List<String> include = input.include() == null || input.include().isEmpty() ? null : input.include();
        AllowedTools allowed = null;
        if (input.allowedTools() != null && !input.allowedTools().toolNames().isEmpty()) {
            String mode = input.allowedTools().mode() == null ? "auto" : input.allowedTools().mode();
            allowed = new AllowedTools(input.allowedTools().toolNames(), mode);
        }
        return new Resolved(input.store(), input.metadata(), input.safetyIdentifier(), input.streamOptions(),
                input.topLogprobs(), input.reasoningEffort(), input.reasoningSummary(), include,
                input.textVerbosity(), input.serviceTier(), input.truncation(), allowed, input.maxToolCalls(),
                input.parallelToolCalls());
    }
}
