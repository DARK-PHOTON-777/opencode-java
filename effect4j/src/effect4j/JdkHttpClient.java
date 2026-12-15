package effect4j;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The runtime's {@link Http.Client} on {@code java.net.http}: the JVM stand-in for upstream's fetch-backed client. */
public final class JdkHttpClient implements Http.Client {
    /** Headers {@code java.net.http} sets itself and rejects from callers. */
    private static final Set<String> RESTRICTED = Set.of("content-length", "host", "connection", "upgrade", "expect");

    static {
        // System proxies + the Windows trust store must be set before the first HttpClient is built.
        NetDefaults.apply();
    }

    /** Fail a dead connect (proxy-only egress, dropped packets) in seconds instead of the OS default of minutes. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    @Override
    public Http.Response execute(Http.Request request) throws Http.TransportException {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(request.url()))
                    .method(request.method(), body(request.body()));
            if (request.headers() != null) {
                request.headers().forEach((name, value) -> {
                    if (value != null && !RESTRICTED.contains(name.toLowerCase(Locale.ROOT))) builder.header(name, value);
                });
            }
            HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            return respond(request, response);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Http.TransportException("Request interrupted: " + request.url(), e);
        } catch (IOException | IllegalArgumentException e) {
            throw new Http.TransportException(String.valueOf(e.getMessage() == null ? e : e.getMessage()), e);
        }
    }

    private static HttpRequest.BodyPublisher body(Object body) {
        if (body == null) return HttpRequest.BodyPublishers.noBody();
        if (body instanceof byte[] bytes) return HttpRequest.BodyPublishers.ofByteArray(bytes);
        if (body instanceof String text) return HttpRequest.BodyPublishers.ofString(text);
        throw new IllegalArgumentException("Unsupported request body: " + body.getClass().getName());
    }

    private static Http.Response respond(Http.Request request, HttpResponse<InputStream> response) {
        Map<String, String> headers = new LinkedHashMap<>();
        response.headers().map().forEach((name, values) -> headers.put(name, String.join(", ", values)));
        InputStream stream = response.body();
        return new Http.Response() {
            private byte[] buffered;

            @Override
            public int status() {
                return response.statusCode();
            }

            @Override
            public Map<String, String> headers() {
                return headers;
            }

            @Override
            public Http.Request request() {
                return request;
            }

            @Override
            public String text() throws IOException {
                return new String(bytes(), StandardCharsets.UTF_8);
            }

            @Override
            public synchronized byte[] bytes() throws IOException {
                if (buffered == null) {
                    try (stream) {
                        buffered = stream.readAllBytes();
                    }
                }
                return buffered;
            }

            @Override
            public InputStream stream() {
                return stream;
            }
        };
    }
}
