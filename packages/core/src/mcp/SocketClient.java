package opencode.core.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Upstream core/src/mcp/socket-client.ts (namespace {@code McpSocketClient}).
 *
 * MCP client transport over a WebSocket that a client app opened to the server. Framing: one JSON-RPC 2.0 message per
 * text frame, no batching. A bad frame is reported through {@code onerror} and the connection stays open. Frames that
 * arrive before {@code start()} are buffered. {@code close()} closes the socket with 1000; {@code onclose} fires once.
 */
public final class SocketClient {
    private SocketClient() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The side of an incoming WebSocket the transport writes to. */
    public interface Socket {
        void send(String text);

        void close(Integer code, String reason);

        default void close(Integer code) {
            close(code, null);
        }
    }

    /** MCP SDK {@code Transport} (a JSON-RPC message is a Jackson tree). */
    public static class Transport {
        public Runnable onclose;
        public Consumer<Throwable> onerror;
        public Consumer<JsonNode> onmessage;
    }

    public interface SocketTransportApi {
        CompletableFuture<Void> start();

        CompletableFuture<Void> send(JsonNode message);

        CompletableFuture<Void> close();

        /** Feeds one inbound text frame. */
        void deliver(String text);

        /** Reports that the socket closed; fires {@code onclose} once. */
        void ended();
    }

    public static final class SocketTransport extends Transport implements SocketTransportApi {
        private enum Phase { ready, open, closed }

        private final Socket socket;
        private final ArrayDeque<String> pending = new ArrayDeque<>();
        private Phase phase = Phase.ready;

        SocketTransport(Socket socket) {
            this.socket = socket;
        }

        private void finish() {
            if (phase == Phase.closed) return;
            phase = Phase.closed;
            pending.clear();
            if (onclose != null) onclose.run();
        }

        private void receive(String text) {
            JsonNode parsed;
            try {
                parsed = deserializeMessage(text);
            } catch (RuntimeException cause) {
                if (onerror != null) onerror.accept(new RuntimeException("Invalid MCP socket frame", cause));
                return;
            }
            if (onmessage != null) onmessage.accept(parsed);
        }

        @Override
        public CompletableFuture<Void> start() {
            if (phase == Phase.closed) return CompletableFuture.failedFuture(new RuntimeException("Not connected"));
            if (phase == Phase.open)
                return CompletableFuture.failedFuture(new RuntimeException("Socket transport already started"));
            phase = Phase.open;
            while (phase == Phase.open && !pending.isEmpty()) receive(pending.poll());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> send(JsonNode message) {
            if (phase != Phase.open) return CompletableFuture.failedFuture(new RuntimeException("Not connected"));
            try {
                socket.send(MAPPER.writeValueAsString(message));
                return CompletableFuture.completedFuture(null);
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            }
        }

        @Override
        public CompletableFuture<Void> close() {
            if (phase == Phase.closed) return CompletableFuture.completedFuture(null);
            Throwable failure = null;
            try {
                socket.close(1000);
            } catch (Throwable t) {
                failure = t;
            }
            finish();
            return failure != null ? CompletableFuture.failedFuture(failure) : CompletableFuture.completedFuture(null);
        }

        @Override
        public void deliver(String text) {
            if (phase == Phase.closed) return;
            // Keep FIFO order when a frame arrives re-entrantly while start() is still flushing.
            if (phase == Phase.ready || !pending.isEmpty()) {
                pending.add(text);
                return;
            }
            receive(text);
        }

        @Override
        public void ended() {
            finish();
        }
    }

    /** MCP SDK {@code deserializeMessage}: parses one JSON-RPC 2.0 message. */
    public static JsonNode deserializeMessage(String text) {
        JsonNode n;
        try {
            n = MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getMessage(), e);
        }
        if (n == null || !n.isObject() || !n.path("jsonrpc").asText("").equals("2.0"))
            throw new IllegalArgumentException("Not a JSON-RPC 2.0 message");
        boolean method = n.path("method").isTextual();
        boolean id = n.has("id") && (n.get("id").isTextual() || n.get("id").isNumber());
        boolean result = n.has("result");
        boolean error = n.path("error").isObject();
        if (!(method || (id && (result || error)))) throw new IllegalArgumentException("Not a JSON-RPC message");
        return n;
    }

    public static SocketTransport make(Socket socket) {
        return new SocketTransport(socket);
    }
}
