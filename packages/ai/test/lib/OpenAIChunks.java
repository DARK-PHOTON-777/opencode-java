package opencode.ai.lib;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of {@code ai/test/lib/openai-chunks.ts}: the chunk envelopes OpenAI Chat and OpenAI-compatible Chat fixtures
 * share. Each returns an ordered map so the JSON keeps upstream's key order; {@code null} values are kept as JSON
 * {@code null}.
 */
public final class OpenAIChunks {
    private OpenAIChunks() {}

    static final String FIXTURE_ID = "chatcmpl_fixture";

    /** Upstream {@code deltaChunk(delta, finishReason = null)}. */
    public static Map<String, Object> deltaChunk(Map<String, Object> delta) {
        return deltaChunk(delta, null);
    }

    public static Map<String, Object> deltaChunk(Map<String, Object> delta, String finishReason) {
        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("delta", delta);
        choice.put("finish_reason", finishReason);
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("id", FIXTURE_ID);
        chunk.put("choices", List.of(choice));
        chunk.put("usage", null);
        return chunk;
    }

    /** Upstream {@code usageChunk(usage)}: no choices, only the usage block. */
    public static Map<String, Object> usageChunk(Map<String, Object> usage) {
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("id", FIXTURE_ID);
        chunk.put("choices", new ArrayList<>());
        chunk.put("usage", usage);
        return chunk;
    }

    /** Upstream {@code finishChunk(reason)}. */
    public static Map<String, Object> finishChunk(String reason) {
        return deltaChunk(new LinkedHashMap<>(), reason);
    }

    /** Upstream {@code toolCallChunk(id, name, args, index = 0)}. */
    public static Map<String, Object> toolCallChunk(String id, String name, String args) {
        return toolCallChunk(id, name, args, 0);
    }

    public static Map<String, Object> toolCallChunk(String id, String name, String args, int index) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("arguments", args);
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("index", index);
        call.put("id", id);
        call.put("function", function);
        Map<String, Object> delta = new LinkedHashMap<>();
        delta.put("role", "assistant");
        delta.put("tool_calls", List.of(call));
        return deltaChunk(delta);
    }
}
