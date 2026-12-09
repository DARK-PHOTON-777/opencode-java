package effect4j.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import effect4j.provider.Sse.SseEvent;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseTest {

    private static List<SseEvent> parse(String raw) throws IOException {
        List<SseEvent> out = new ArrayList<>();
        Sse.read(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)), out::add);
        return out;
    }

    @Test
    void ignoresCommentsAndReadsEventAndData() throws IOException {
        var events = parse(": keep-alive\nevent: message\ndata: hello\n\n");
        assertThat(events).containsExactly(new SseEvent("message", "hello"));
    }

    @Test
    void dataWithoutLeadingSpaceIsAccepted() throws IOException {
        assertThat(parse("data:x\n\n")).containsExactly(new SseEvent(null, "x"));
    }

    @Test
    void handlesCrlfLineEndings() throws IOException {
        var events = parse("data: a\r\n\r\ndata: b\r\n\r\n");
        assertThat(events).containsExactly(new SseEvent(null, "a"), new SseEvent(null, "b"));
    }

    @Test
    void joinsMultiLineDataWithNewline() throws IOException {
        assertThat(parse("data: line1\ndata: line2\n\n"))
                .containsExactly(new SseEvent(null, "line1\nline2"));
    }

    @Test
    void flushesTrailingEventAtEof() throws IOException {
        assertThat(parse("data: first\n\ndata: last")) // no terminating blank line
                .containsExactly(new SseEvent(null, "first"), new SseEvent(null, "last"));
    }
}
