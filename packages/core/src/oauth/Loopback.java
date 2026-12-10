package opencode.core.oauth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import effect4j.Deferred;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Eff;
import java.io.IOException;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Port of oauth/loopback.ts (namespace {@code OauthLoopback}). Listens for one OAuth login's browser callback on a
 * loopback port.
 *
 * <p>Node-to-JDK mapping: {@code node:http} becomes {@link HttpServer} and {@code ServerResponse} becomes
 * {@link HttpExchange}. {@code closeAllConnections} maps to closing the server's exchanges. The lazy
 * {@code import("node:http")} has no JVM equivalent, so the listener is created when {@link #listenLoopback} runs.
 */
public final class Loopback {
    private Loopback() {}

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Upstream {@code Pkce}. */
    public record Pkce(String verifier, String challenge) {}

    /** Generates a random base64url token for OAuth state, nonce, or PKCE verifiers. */
    public static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static String random() {
        return random(32);
    }

    /** Generates a login's PKCE verifier and its S256 challenge for the authorization endpoint. */
    public static Effect<Pkce, Object> pkce(int bytes) {
        return Effect.tryCatch(() -> {
            String verifier = random(bytes);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8));
            return new Pkce(verifier, Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        }, e -> e);
    }

    public static Effect<Pkce, Object> pkce() {
        return pkce(32);
    }

    /** Upstream {@code LoopbackOptions}. {@code host} null means 127.0.0.1; {@code fallbackPort}/{@code inUse} may be null. */
    public record LoopbackOptions(Consumer<HttpExchange> handler, int port, String host, Integer fallbackPort,
            java.util.function.IntFunction<String> inUse, boolean closeConnections) {}

    /** A bound loopback listener; {@code close} is the scope finalizer. */
    public record Listener(HttpServer server, int port, boolean closeConnections) implements AutoCloseable {
        @Override
        public void close() {
            server.stop(0);
        }
    }

    /**
     * Upstream {@code listenLoopback}: binds, falling back to {@code fallbackPort} when the preferred port is busy,
     * otherwise failing with the {@code inUse} message (or the bind error).
     */
    public static Effect<Listener, Object> listenLoopback(LoopbackOptions options) {
        return Effect.tryCatch(() -> {
            String host = options.host() == null ? "127.0.0.1" : options.host();
            HttpServer server;
            try {
                server = bind(host, options.port(), options.handler());
            } catch (BindException e) {
                if (options.fallbackPort() != null) {
                    server = bind(host, options.fallbackPort(), options.handler());
                } else if (options.inUse() != null) {
                    throw new IllegalStateException(options.inUse().apply(options.port()), e);
                } else {
                    throw e;
                }
            }
            return new Listener(server, server.getAddress().getPort(), options.closeConnections());
        }, e -> e);
    }

    private static HttpServer bind(String host, int port, Consumer<HttpExchange> handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", handler::accept);
        server.start();
        return server;
    }

    /** Upstream {@code answer}: answers the browser's pending callback request with the login's outcome. */
    public static Effect<Void, Object> answer(HttpExchange response, String provider, String error) {
        return Effect.sync(() -> {
            if (response == null) return null;
            String body = error != null
                    ? Page.error(error, new Page.CallbackPageOptions(provider))
                    : Page.success(new Page.CallbackPageOptions(provider));
            respond(response, error != null ? 400 : 200, body);
            return null;
        });
    }

    /** Writes an HTML response and closes the exchange. */
    static void respond(HttpExchange ex, int status, String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/html");
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException e) {
            // The browser went away; nothing to answer.
        } finally {
            ex.close();
        }
    }

    /** Upstream {@code CodeCallback}. {@code response} is the browser's pending callback request (null for a paste). */
    public record CodeCallback(String code, Redirect.SearchParams params, HttpExchange response) {}

    /** Upstream {@code CodeFlowOptions}. Nullable members are undefined. */
    public record CodeFlowOptions(String provider, String path, Integer port, String host,
            java.util.function.IntFunction<String> inUse, Boolean ignoreStateMismatch,
            java.util.function.BiFunction<Redirect.SearchParams, String, String> error,
            java.util.function.BiPredicate<Redirect.SearchParams, String> cancelled) {}

    /** The running code flow: the values the caller sends to the provider, plus its exchange and submit hooks. */
    public record CodeFlow(String verifier, String challenge, String state, int port, String redirect,
            Function<Function<CodeCallback, Effect<?, Object>>, Effect<?, Object>> callback,
            Function<String, Effect<Void, Exception>> submit) {}

    /**
     * Upstream {@code codeFlow}: a PKCE authorization-code loopback listener that holds the browser's GET callback
     * open until the token exchange completes, rejects duplicate callbacks with 409, and supports pasted redirects.
     */
    public static Effect<CodeFlow, Object> codeFlow(CodeFlowOptions options) {
        return pkce().flatMap(generated -> Effect.tryCatch(() -> {
            String host = options.host() == null ? "127.0.0.1" : options.host();
            String path = options.path() == null ? "/callback" : options.path();
            String state = random();
            Deferred<CodeCallback, Exception> pending = Deferred.makeUnsafe();
            java.util.function.BiFunction<Redirect.SearchParams, String, String> checkError =
                    options.error() != null ? options.error() : Loopback::defaultCallbackError;
            java.util.function.BiPredicate<Redirect.SearchParams, String> isCancelled = options.cancelled() != null
                    ? options.cancelled()
                    : (params, expected) -> expected.equals(params.get("state")) && "access_denied".equals(params.get("error"));

            Consumer<HttpExchange> handler = exchange -> {
                URI uri = exchange.getRequestURI();
                Redirect.SearchParams params = new Redirect.SearchParams(uri.getRawQuery() == null ? "" : uri.getRawQuery());
                if (!"GET".equals(exchange.getRequestMethod()) || !path.equals(uri.getPath())) {
                    respond(exchange, 404, "");
                    return;
                }
                if (Boolean.TRUE.equals(options.ignoreStateMismatch()) && !state.equals(params.get("state"))) {
                    respond(exchange, 400, "Invalid OAuth state");
                    return;
                }
                String error = checkError.apply(params, state);
                if (error != null) {
                    respond(exchange, 400, isCancelled.test(params, state)
                            ? Page.cancelled(new Page.CallbackPageOptions(options.provider()))
                            : Page.error(error, new Page.CallbackPageOptions(options.provider())));
                    Deferred.doneUnsafe(pending, Exit.fail(new Exception(error)));
                    return;
                }
                String code = params.get("code") == null ? "" : params.get("code");
                if (!Deferred.doneUnsafe(pending, Exit.succeed(new CodeCallback(code, params, exchange)))) {
                    respond(exchange, 409, "OAuth callback already received");
                }
            };

            Listener listener = effect4j.Eff.await(listenLoopback(new LoopbackOptions(handler,
                    options.port() == null ? 0 : options.port(), host, null, options.inUse(), true)));
            String redirect = "http://" + host + ":" + listener.port() + path;
            Function<Function<CodeCallback, Effect<?, Object>>, Effect<?, Object>> callback = exchange ->
                    Effect.tryCatch(() -> {
                        CodeCallback received = effect4j.Eff.await(Deferred.await(pending));
                        try {
                            Object out = effect4j.Eff.await(exchange.apply(received));
                            effect4j.Eff.await(answer(received.response(), options.provider(), null));
                            return out;
                        } catch (RuntimeException e) {
                            effect4j.Eff.await(answer(received.response(), options.provider(),
                                    e.getMessage() != null ? e.getMessage() : options.provider() + " sign-in failed"));
                            throw e;
                        }
                    }, e -> e);
            Function<String, Effect<Void, Exception>> submit = options.error() != null
                    ? pasted -> Redirect.pasted(pasted, state).flatMap(result -> settlePasted(pending, result, state, checkError))
                    : Redirect.submit(new Redirect.SubmitInput<>(state, pending,
                            (code, params, url) -> new CodeCallback(code, params, null)));
            return new CodeFlow(generated.verifier(), generated.challenge(), state, listener.port(), redirect, callback, submit);
        }, e -> e));
    }

    /** A pasted redirect settles the pending callback as the browser's redirect would. */
    private static Effect<Void, Exception> settlePasted(Deferred<CodeCallback, Exception> pending,
            Redirect.Result result, String state, java.util.function.BiFunction<Redirect.SearchParams, String, String> checkError) {
        Redirect.SearchParams params = result instanceof Redirect.Failure f ? f.params() : ((Redirect.Success) result).params();
        String error = checkError.apply(params, state);
        if (error != null) return Deferred.<CodeCallback, Exception, Exception>fail(pending, new Exception(error)).asVoid();
        String code = params.get("code") == null ? "" : params.get("code");
        return Deferred.<CodeCallback, Exception, Exception>succeed(pending, new CodeCallback(code, params, null)).asVoid();
    }

    static String defaultCallbackError(Redirect.SearchParams params, String state) {
        if (!state.equals(params.get("state"))) return "Invalid OAuth state";
        if (params.has("error")) {
            String desc = params.get("error_description");
            if (desc != null && !desc.isEmpty()) return desc;
            String err = params.get("error");
            return err != null && !err.isEmpty() ? err : "Authorization denied";
        }
        String code = params.get("code");
        return code != null && !code.trim().isEmpty() ? null : "Missing authorization code";
    }
}
