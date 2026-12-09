package opencode.ai.utils;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

public final class Record {
    private Record() {}

    /** Plain-record narrowing. Excludes arrays so JSON object checks don't accept tuples as key/value bags. */
    public static boolean isRecord(Object value) {
        if (value instanceof JsonNode n) return n.isObject();
        return value instanceof Map<?, ?>;
    }
}
