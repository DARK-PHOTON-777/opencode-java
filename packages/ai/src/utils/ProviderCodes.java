package opencode.ai.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Upstream {@code ai/src/utils/provider-codes.ts} (no namespace export). */
public final class ProviderCodes {
    private ProviderCodes() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Upstream {@code Schema.decodeUnknownOption(Json)}, then {@code Option.getOrUndefined}: null when invalid. */
    private static Object decodeJsonOrNull(String value) {
        try {
            return Json.decodeJson(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asRecord(Object value) {
        if (value instanceof JsonNode n && n.isObject()) value = MAPPER.convertValue(n, Map.class);
        return Record.isRecord(value) ? (Map<String, Object>) value : null;
    }

    private static Object get(Map<String, Object> map, String key) {
        return map == null ? null : map.get(key);
    }

    /**
     * Error codes a provider error body carries, in their original case. The first is its primary code
     * ({@code AIError.code}).
     */
    public static List<String> providerCodes(Object value) {
        Object decoded = value instanceof String s ? decodeJsonOrNull(s) : value;
        Map<String, Object> root = asRecord(decoded);
        if (root == null) return List.of();
        Map<String, Object> error = asRecord(root.get("error"));
        Map<String, Object> inner = error != null ? asRecord(error.get("innererror")) : null;
        Map<String, Object> metadata = error != null ? asRecord(error.get("metadata")) : null;
        Map<String, Object> response = asRecord(root.get("response"));
        Map<String, Object> responseError = response != null ? asRecord(response.get("error")) : null;
        Map<String, Object> exception = asRecord(root.get("exception"));

        List<Object> all = new ArrayList<>();
        all.add(root.get("code"));
        all.addAll(awsErrorType(root.get("__type")));
        all.addAll(awsErrorType(root.get("code")));
        all.add(root.get("error_type"));
        all.add(get(error, "code"));
        all.add(get(error, "type"));
        all.add(get(error, "status"));
        all.add(get(error, "error_type"));
        // Google `google.rpc.ErrorInfo` details carry the specific reason.
        Object details = get(error, "details");
        if (details instanceof List<?> list) {
            for (Object detail : list) {
                Map<String, Object> d = asRecord(detail);
                all.add(d != null ? d.get("reason") : null);
            }
        } else if (details instanceof JsonNode n && n.isArray()) {
            for (JsonNode detail : n) {
                Map<String, Object> d = asRecord(detail);
                all.add(d != null ? d.get("reason") : null);
            }
        }
        all.add(get(inner, "code"));
        all.add(get(metadata, "error_type"));
        all.add(get(responseError, "code"));
        all.add(get(response, "error_type"));
        all.add(get(exception, "type"));

        List<String> out = new ArrayList<>();
        for (Object item : all) {
            if (item instanceof String s) out.add(s);
        }
        return out;
    }

    // AWS restJson1 reports the modeled error in `X-Amzn-Errortype`, `__type` or `code`, possibly
    // namespaced (`ns#Name`) or suffixed (`Name:uri`). Keep the shape name only.
    // https://smithy.io/2.0/aws/protocols/aws-restjson1-protocol.html#operation-error-serialization
    public static List<String> awsErrorType(Object value) {
        return value instanceof String s
            ? List.of(s.replaceFirst("(?s):.*", "").replaceFirst("^[^#]*#", ""))
            : List.of();
    }
}
