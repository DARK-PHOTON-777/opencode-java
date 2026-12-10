package opencode.ai.route.transport;

import effect4j.Effect;
import effect4j.Stream;
import java.util.Map;
import java.util.function.Supplier;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.HttpContext;

/**
 * Upstream {@code ai/src/route/transport/websocket-channel.ts} (types only).
 *
 * <p>Nested types mirror the TS exports: {@link WebSocketChannelExecutor}, {@link WebSocketChannelExecution},
 * {@link WebSocketChannelExchange}, {@link WebSocketChannelDriver}, {@link ChannelCreate}, {@link ChannelObservation},
 * {@link ChannelCheckpoint}. Headers are {@code Map<String, String>}; TS {@code Headers.Headers} is simplified to a map.
 */
public final class WebsocketChannel {
    private WebsocketChannel() {}

    /** TS {@code WebSocketChannelExecutor}. */
    public interface WebSocketChannelExecutor {
        Effect<WebSocketChannelExecution, AIError> execute(WebSocketChannelExchange exchange);
    }

    /** TS {@code WebSocketChannelExecution}. {@code complete} commits staged state after the decoded stream ends. */
    public record WebSocketChannelExecution(Stream<String, AIError> frames, HttpContext http, Effect<Void, Object> complete) {}

    /** TS {@code WebSocketChannelExchange}. */
    public record WebSocketChannelExchange(Connect connect, Supplier<Stream<String, AIError>> fallback,
            WebSocketChannelDriver driver) {

        /**
         * Connection target. {@code rotateAfterMs} is the provider-safe connection age after which the executor should
         * reconnect before sending; null when absent.
         */
        public record Connect(String url, Map<String, String> headers, Long rotateAfterMs) {}
    }

    /** TS {@code WebSocketChannelDriver}. */
    public interface WebSocketChannelDriver {
        Effect<ChannelCreate, AIError> create(ChannelCheckpoint checkpoint);

        Effect<ChannelObservation, AIError> observe(ChannelCreate create, String frame);
    }

    /** TS {@code ChannelCreate}: the message to send and whether it is a full or incremental request. */
    public record ChannelCreate(String message, String mode) {}

    /** TS {@code ChannelCheckpoint}. */
    public record ChannelCheckpoint(String protocol, Object value) {}

    /** TS {@code ChannelObservation}, discriminated by {@link #type()}. */
    public sealed interface ChannelObservation {
        String type();

        record Frame(String frame) implements ChannelObservation {
            public String type() { return "frame"; }
        }

        /** {@code checkpoint} is null when absent. */
        record Completed(String frame, ChannelCheckpoint checkpoint) implements ChannelObservation {
            public String type() { return "completed"; }
        }

        record Incomplete(String frame) implements ChannelObservation {
            public String type() { return "incomplete"; }
        }

        record ProviderFailure(AIError error) implements ChannelObservation {
            public String type() { return "provider-failure"; }
        }

        /** TS has two {@code rejected} variants differing only in {@code recovery}: {@code retry-full} or {@code rotate-and-retry-full}. */
        record Rejected(AIError error, String recovery) implements ChannelObservation {
            public String type() { return "rejected"; }
        }
    }
}
