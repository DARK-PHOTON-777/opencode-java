package effect4j.provider;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

public final class Sse {
    private Sse() {}

    public record SseEvent(String event, String data) {}

    public static void read(InputStream in, Consumer<SseEvent> onEvent) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String event = null;
        StringBuilder data = null;
        String line;
        while ((line = r.readLine()) != null) { // handles LF, CR, CRLF
            if (line.isEmpty()) {
                if (data != null) onEvent.accept(new SseEvent(event, data.toString()));
                event = null;
                data = null;
                continue;
            }
            if (line.charAt(0) == ':') continue;
            int c = line.indexOf(':');
            String field = c < 0 ? line : line.substring(0, c);
            String value = c < 0 ? "" : line.substring(c + 1);
            if (value.startsWith(" ")) value = value.substring(1);
            switch (field) {
                case "event" -> event = value;
                case "data" -> {
                    if (data == null) data = new StringBuilder(value);
                    else data.append('\n').append(value);
                }
                default -> { }
            }
        }
        if (data != null) onEvent.accept(new SseEvent(event, data.toString()));
    }
}
