package opencode.ai.lib;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;

/**
 * Port of {@code ai/test/lib/sse.ts}: deterministic SSE bodies for tests. Chunks that are not strings are serialized as
 * JSON; strings are written as they are.
 */
public final class Sse {
    private Sse() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Upstream {@code sseEvents(...chunks)}: each chunk as a {@code data:} frame, then {@code data: [DONE]}. */
    public static String sseEvents(Object... chunks) {
        StringBuilder out = new StringBuilder();
        for (Object chunk : chunks) out.append(formatChunk(chunk));
        return out + "data: [DONE]\n\n";
    }

    private static String formatChunk(Object chunk) {
        return "data: " + data(chunk) + "\n\n";
    }

    /** Upstream {@code sseNamedEvent(event, data)}: an {@code event:} line and a {@code data:} line, no blank line. */
    public static String sseNamedEvent(String event, Object data) {
        return "event: " + event + "\ndata: " + data(data);
    }

    /** Upstream {@code sseRaw(...lines)}: each line followed by a blank line. */
    public static String sseRaw(String... lines) {
        StringBuilder out = new StringBuilder();
        for (String line : Arrays.asList(lines)) out.append(line).append("\n\n");
        return out.toString();
    }

    /** Upstream {@code sseRaw} over a list. */
    public static String sseRaw(List<String> lines) {
        return sseRaw(lines.toArray(String[]::new));
    }

    private static String data(Object value) {
        if (value instanceof String s) return s;
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("SSE chunk is not JSON-serializable", e);
        }
    }
}
