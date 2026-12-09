package opencode.core.mcp;

import effect4j.Schema;
import effect4j.schema.TaggedErr;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;

/** Upstream core/src/mcp/event-stream.ts. */
public final class EventStream {
    private EventStream() {}

    /** Delay before reopening attempt {@code n} (0-based) with no jitter: min(exponential(1s), spaced(30s)). */
    public static Duration reopenBase(int attempt) {
        double ms = 1000.0 * Math.pow(2, Math.min(attempt, 30));
        return Duration.ofMillis((long) Math.min(ms, 30_000.0));
    }

    /**
     * A dropped event stream or list-change listener reopens after a delay growing from a second to about 30 seconds,
     * jittered (0.8x to 1.2x, as Effect's Schedule.jittered) so connections that broke together don't reopen together.
     */
    public static final IntFunction<Duration> reopen = attempt -> {
        long base = reopenBase(attempt).toMillis();
        double factor = 0.8 + ThreadLocalRandom.current().nextDouble() * 0.4;
        return Duration.ofMillis((long) (base * factor));
    };

    public static final String REJECTED_TAG = "MCP.EventStreamRejectedError";
    public static final String TERMINATED_TAG = "MCP.EventStreamTerminatedError";

    /**
     * The server refused the subscription, as for an unknown event type, bad arguments or missing access.
     * Experimental: MCP Events is a beta extension; may change without compatibility guarantees.
     */
    public static final Schema<TaggedErr> EventStreamRejectedError = Schema.taggedError(REJECTED_TAG, fields(false));

    /**
     * The server ended the subscription, as when access was revoked or the event type was removed or changed.
     * Experimental: MCP Events is a beta extension; may change without compatibility guarantees.
     */
    public static final Schema<TaggedErr> EventStreamTerminatedError =
            Schema.taggedError(TERMINATED_TAG, fields(true));

    private static Map<String, Schema<?>> fields(boolean data) {
        Map<String, Schema<?>> f = new LinkedHashMap<>();
        f.put("server", Schema.string());
        f.put("code", Schema.number());
        f.put("message", Schema.string());
        if (data) f.put("data", Schema.optional(Schema.json()));
        return f;
    }

    public static TaggedErr rejected(String server, long code, String message) {
        return Schema.decodeUnknownSync(
                EventStreamRejectedError, Map.of("_tag", REJECTED_TAG, "server", server, "code", code, "message", message));
    }

    public static TaggedErr terminated(String server, long code, String message, Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("_tag", TERMINATED_TAG);
        m.put("server", server);
        m.put("code", code);
        m.put("message", message);
        if (data != null) m.put("data", data);
        return Schema.decodeUnknownSync(EventStreamTerminatedError, m);
    }
}
