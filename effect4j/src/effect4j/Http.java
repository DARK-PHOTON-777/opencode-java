package effect4j;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/**
 * Minimal shim for the {@code effect/http} surface the AI route layer uses (HttpClient, HttpClientRequest,
 * HttpClientResponse, Headers, HttpMiddleware). Only the shape is modelled; a concrete client is supplied by the
 * runtime (JDK HttpClient or a test double).
 */
public final class Http {
    private Http() {}

    /** HttpClientRequest: method, url, headers and an opaque body. */
    public record Request(String method, String url, Map<String, String> headers, Object body) {}

    /** HttpClientResponse: status, headers, originating request and body readers. */
    public interface Response {
        int status();

        Map<String, String> headers();

        Request request();

        String text() throws IOException;

        byte[] bytes() throws IOException;

        InputStream stream() throws IOException;
    }

    /** HttpClient.execute. Transport failures are thrown as {@link TransportException}. */
    public interface Client {
        Response execute(Request request) throws TransportException;
    }

    /** The "next" handler handed to a middleware. */
    public interface Handler {
        Response apply(Request request) throws Exception;
    }

    /** HttpMiddleware: sees the request first and the response last. */
    public interface Middleware {
        Response apply(Request request, Handler next) throws Exception;
    }

    /** A transport-level failure (the native cause is kept). */
    public static final class TransportException extends Exception {
        private static final long serialVersionUID = 1L;

        public TransportException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
