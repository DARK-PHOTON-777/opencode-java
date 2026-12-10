package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Effect;
import effect4j.Stream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Upstream {@code ai/src/route/framing.ts}, exported as the namespace {@code Framing}. Decodes a streaming HTTP body
 * into provider-protocol frames: SSE, newline-delimited lines, or the whole body as one frame.
 */
public final class Framing {
    private Framing() {}

    /** {@code Definition<Frame>}: framing step plus the optional wire-body and raw-value projections. */
    public record Definition<Frame>(
            String id,
            Function<Stream<byte[], AIError>, Stream<Frame, AIError>> frame,
            Function<Frame, String> body,
            Function<Frame, Object> raw) {}

    /** Minimal Server-Sent Events channel decoder (the `effect/encoding/Sse` parser). */
    static final class SseParser {
        /** One dispatched SSE event; {@code event} defaults to "message". */
        record Event(String event, String data) {}

        private final StringBuilder buffer = new StringBuilder();
        private final List<Event> pending = new ArrayList<>();
        private String eventName;
        private final StringBuilder data = new StringBuilder();
        private boolean hasData;

        /** Feeds a chunk and returns the events completed by it. */
        List<Event> feed(String chunk) {
            buffer.append(chunk);
            int start = 0;
            int nl;
            while ((nl = indexOfEol(buffer, start)) >= 0) {
                String line = buffer.substring(start, nl);
                int next = nl + (buffer.charAt(nl) == '\r' && nl + 1 < buffer.length()
                        && buffer.charAt(nl + 1) == '\n' ? 2 : 1);
                start = next;
                line(line);
            }
            buffer.delete(0, start);
            List<Event> out = new ArrayList<>(pending);
            pending.clear();
            return out;
        }

        private static int indexOfEol(CharSequence s, int from) {
            for (int i = from; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\n') return i;
                if (c == '\r') {
                    if (i + 1 == s.length()) return -1; // wait for the LF that may follow
                    return i;
                }
            }
            return -1;
        }

        private void line(String line) {
            if (line.isEmpty()) {
                if (hasData) pending.add(new Event(eventName == null ? "message" : eventName, data.toString()));
                eventName = null;
                data.setLength(0);
                hasData = false;
                return;
            }
            if (line.startsWith(":")) return;
            int colon = line.indexOf(':');
            String field = colon < 0 ? line : line.substring(0, colon);
            String value = colon < 0 ? "" : line.substring(colon + 1);
            if (value.startsWith(" ")) value = value.substring(1);
            switch (field) {
                case "event" -> eventName = value;
                case "data" -> {
                    if (hasData) data.append('\n');
                    data.append(value);
                    hasData = true;
                }
                default -> {
                    // id and retry are control fields: ignored without interrupting the stream.
                }
            }
        }
    }

    /**
     * {@code framing} step for Server-Sent Events. Decodes UTF-8, runs the SSE channel decoder, optionally filters
     * named events, and drops empty events and known keepalives. {@code [DONE]} is dropped by default or retained
     * for protocols that use it as their stream boundary.
     */
    public static Stream<String, AIError> sseFraming(
            Stream<byte[], AIError> bytes, Set<String> events, boolean includeDone) {
        return Stream.suspend(() -> {
            SseParser parser = new SseParser();
            return Stream.decodeText(bytes).flatMap(chunk ->
                    Stream.fromIterable(parser.feed(chunk).stream()
                            .filter(event -> (events == null || events.contains(event.event()))
                                    && !event.data().isEmpty()
                                    // A proxy's empty flush serialized as a bare `data: null` carries nothing.
                                    && !event.data().equals("null")
                                    // Vertex AI partner models send their SSE keepalive as `data: : keepalive`.
                                    && !event.data().equals(": keepalive")
                                    && (!event.data().equals("[DONE]") || includeDone
                                            || (events != null && !event.event().equals("message"))))
                            .map(SseParser.Event::data)
                            .toList()));
        });
    }

    /** Server-Sent Events framing. Used by every JSON-streaming HTTP provider. */
    public static final Definition<String> sse = new Definition<>("sse",
            bytes -> sseFraming(bytes, null, false), null, null);

    /** Server-Sent Events framing that retains the conventional {@code [DONE]} sentinel. */
    public static final Definition<String> sseWithDone = new Definition<>("sse",
            bytes -> sseFraming(bytes, null, true), null, null);

    /** SSE framing restricted to protocol-recognized event names. */
    public static Definition<String> sseEvents(Set<String> events) {
        return new Definition<>("sse", bytes -> sseFraming(bytes, events, false), null, null);
    }

    /** Newline-delimited framing; blank lines are dropped. */
    public static final Definition<String> lines = new Definition<>("lines",
            bytes -> Stream.splitLines(Stream.decodeText(bytes)).filter(line -> !line.trim().isEmpty()),
            null, null);

    /** The whole body as one frame. */
    public static final Definition<String> document = new Definition<>("document",
            bytes -> Stream.fromEffect(Stream.decodeText(bytes).runCollect().map(parts -> String.join("", parts))),
            null, null);
}
