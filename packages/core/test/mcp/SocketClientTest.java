package opencode.core.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Upstream core/test/mcp/socket-client.test.ts. */
class SocketClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    // What a delivered frame makes its handler do: nothing, deliver another frame, or end the socket.
    enum Then { Nothing, Frame, End }

    enum Tag { Frame, Start, Send, Close, End }

    record Op(Tag tag, boolean valid, Then then) {}

    enum Phase { Ready, Open, Closed }

    record Item(int id, boolean valid, Then then) {}

    // Stand-in for fast-check: a seeded random op generator (arrays up to 20 long).
    private static Op op(Random r) {
        if (r.nextBoolean()) return new Op(Tag.Frame, r.nextBoolean(), Then.values()[r.nextInt(3)]);
        Tag[] t = {Tag.Start, Tag.Send, Tag.Close, Tag.End};
        return new Op(t[r.nextInt(4)], false, Then.Nothing);
    }

    private static void react(Then then, Runnable frame, Runnable end) {
        switch (then) {
            case Nothing -> {}
            case Frame -> frame.run();
            case End -> end.run();
        }
    }

    /** Mutable model state. */
    static final class Model {
        Phase phase = Phase.Ready;
        int next = 0;
        ArrayDeque<Item> queue = new ArrayDeque<>();
        boolean flushing = false;
        List<Integer> delivered = new ArrayList<>();
        int errors = 0;
        int closes = 0;
        List<Integer> closed = new ArrayList<>();
        int sent = 0;

        void arrive(boolean valid, Then then) {
            Item item = new Item(next++, valid, then);
            if (phase == Phase.Closed) return;
            queue.add(item);
            if (phase == Phase.Open) flush();
        }

        void flush() {
            if (flushing) return;
            flushing = true;
            Item item = queue.poll();
            while (item != null) {
                if (!item.valid()) {
                    errors++;
                } else {
                    delivered.add(item.id());
                    react(item.then(), () -> arrive(true, Then.Nothing), this::end);
                }
                item = phase == Phase.Open ? queue.poll() : null;
            }
            flushing = false;
        }

        void end() {
            if (phase == Phase.Closed) return;
            phase = Phase.Closed;
            queue = new ArrayDeque<>();
            closes++;
        }
    }

    private static boolean ok(java.util.concurrent.CompletableFuture<Void> f) {
        try {
            f.get();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void run(List<Op> ops) throws Exception {
        List<String> sent = new ArrayList<>();
        List<Integer> closedCodes = new ArrayList<>();
        SocketClient.SocketTransport transport = SocketClient.make(new SocketClient.Socket() {
            public void send(String text) { sent.add(text); }
            public void close(Integer code, String reason) { closedCodes.add(code); }
        });
        List<Integer> messages = new ArrayList<>();
        int[] errors = {0};
        int[] closes = {0};
        // What each frame asks the transport to do once it is delivered, by id.
        Map<Integer, Then> after = new HashMap<>();
        int[] next = {0};
        class Frames {
            void frame(boolean valid, Then then) {
                int id = next[0]++;
                after.put(id, then);
                transport.deliver(valid ? "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"ping\"}" : "not json");
            }
        }
        Frames frames = new Frames();
        transport.onmessage = message -> {
            int id = message.has("id") ? message.get("id").asInt() : -1;
            messages.add(id);
            react(after.getOrDefault(id, Then.Nothing), () -> frames.frame(true, Then.Nothing), transport::ended);
        };
        transport.onerror = e -> errors[0]++;
        transport.onclose = () -> closes[0]++;

        Model model = new Model();
        for (Op step : ops) {
            switch (step.tag()) {
                case Frame -> {
                    model.arrive(step.valid(), step.then());
                    frames.frame(step.valid(), step.then());
                }
                case End -> {
                    model.end();
                    transport.ended();
                }
                case Send -> {
                    JsonNode msg = JSON.readTree("{\"jsonrpc\":\"2.0\",\"id\":\"out\",\"method\":\"ping\"}");
                    boolean s = ok(transport.send(msg));
                    assertThat(s).isEqualTo(model.phase == Phase.Open);
                    if (s) model.sent++;
                }
                case Close -> {
                    if (model.phase != Phase.Closed) model.closed.add(1000);
                    model.end();
                    transport.close().get();
                }
                case Start -> {
                    boolean ready = model.phase == Phase.Ready;
                    if (ready) {
                        model.phase = Phase.Open;
                        model.flush();
                    }
                    boolean started = ok(transport.start());
                    assertThat(started).isEqualTo(ready);
                }
            }
        }
        assertThat(messages).isEqualTo(model.delivered);
        assertThat(errors[0]).isEqualTo(model.errors);
        assertThat(closes[0]).isEqualTo(model.closes);
        assertThat(closedCodes).isEqualTo(model.closed);
        assertThat(sent).hasSize(model.sent);
    }

    @Nested
    @DisplayName("McpSocketClient")
    class McpSocketClient {
        @Test
        @DisplayName("delivers, sends and closes as the model says for any sequence")
        void model() throws Exception {
            Random r = new Random(60694);
            for (int run = 0; run < 300; run++) {
                List<Op> ops = new ArrayList<>();
                int n = r.nextInt(21);
                for (int i = 0; i < n; i++) ops.add(op(r));
                run(ops);
            }
        }

        @Test
        @Disabled("needs: @modelcontextprotocol/client + @modelcontextprotocol/server (MCP SDK Client/McpServer)")
        @DisplayName("carries an MCP session between the SDK client and server")
        void session() {}
    }
}
