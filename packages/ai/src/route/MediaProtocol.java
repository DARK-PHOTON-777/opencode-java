package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Schema;
import effect4j.Stream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.ai.Generation;

/**
 * Upstream {@code ai/src/route/media-protocol.ts}, exported as the namespace {@code MediaProtocol}. Protocol kinds
 * (inline, queued, streamed) and the response helpers shared by every media protocol.
 *
 * <p>Query parameters are a {@code Map<String, Object>} whose values are a {@code String} or a {@code List<String>}
 * (array values become repeated parameters). Upstream's intersection type {@code Request & {mode}} is modelled by
 * {@link Media.Addressed}.
 */
public final class MediaProtocol {
    private MediaProtocol() {}

    // ---------------------------------------------------------------------
    // Bodies
    // ---------------------------------------------------------------------

    /** The request body: JSON, multipart form data, or raw bytes. */
    public sealed interface Body permits Body.Json, Body.Multipart, Body.Binary {
        /** {@code {type:"json", value, query?}}. */
        record Json(Map<String, Object> value, Map<String, Object> query) implements Body {}

        /** {@code {type:"multipart", value: FormData}}; the form is an opaque runtime value. */
        record Multipart(Object value) implements Body {}

        /** {@code {type:"binary", value, contentType, query?}}. */
        record Binary(byte[] value, String contentType, Map<String, Object> query) implements Body {}
    }

    /** {@code json(value, query?)}. */
    public static Body json(Map<String, Object> value, Map<String, Object> query) {
        return new Body.Json(value, query);
    }

    /** {@code json(value)}. */
    public static Body json(Map<String, Object> value) {
        return new Body.Json(value, null);
    }

    /** {@code multipart(value)}. */
    public static Body multipart(Object value) {
        return new Body.Multipart(value);
    }

    /** {@code binary(value, contentType, query?)}. */
    public static Body binary(byte[] value, String contentType, Map<String, Object> query) {
        return new Body.Binary(value, contentType, query);
    }

    /** {@code Send}: POST a body to a path of the route's base URL. */
    @FunctionalInterface
    public interface Send {
        Effect<Http.Response, AIError> apply(String path, Body body);
    }

    /** {@code Prepare<Request>}: runs after unsupported-field rejection and before {@code body.from}. */
    @FunctionalInterface
    public interface Prepare<Request> {
        Effect<Request, AIError> apply(Request request, Send send);
    }

    /** {@code DecodeContext<Request>}. */
    public record DecodeContext<Request>(Request request, Body body) {}

    /** {@code body.from}: a request into its body. */
    @FunctionalInterface
    public interface BodyFrom<Request> {
        Effect<Body, AIError> from(Request request);
    }

    /** {@code response.decode}: a response into the protocol's output. */
    @FunctionalInterface
    public interface ResponseDecode<Request, Response> {
        Effect<Response, AIError> decode(Http.Response response, DecodeContext<Request> context);
    }

    // ---------------------------------------------------------------------
    // Protocol kinds
    // ---------------------------------------------------------------------

    /**
     * One request, one response. JSON or multipart in; JSON or raw bytes out. {@code unsupported} lists common request
     * fields this protocol cannot lower; the route rejects them before {@code bodyFrom} runs.
     */
    public record Inline<Request, Response>(
            String kind,
            String id,
            String provider,
            List<String> unsupported,
            BodyFrom<Request> bodyFrom,
            ResponseDecode<Request, Response> decode) {}

    /** Builds an {@link Inline} from a route identity. */
    public static <Request, Response> Inline<Request, Response> inline(
            Identity route, List<String> unsupported, BodyFrom<Request> bodyFrom,
            ResponseDecode<Request, Response> decode) {
        return new Inline<>("inline", route.id(), route.provider(), unsupported, bodyFrom, decode);
    }

    /** {@code Started<Token>}: the job's token plus its first status. */
    public record Started<Token>(Token token, Generation.Status status) {}

    /** Identifies the polling model: its id and provider. */
    public record PollModel(String id, String provider) {}

    /**
     * {@code credentials}: what an authenticated download of a URL needs (the headers a GET would send and the caller's
     * scoped middleware). Partial {@code Media.AssetOptions}: {@code headers} and {@code middleware} only.
     */
    public record Credentials(Map<String, String> headers, Http.Middleware middleware) {}

    /** {@code PollContext<Token>}: a follow-up call's inputs. */
    public record PollContext<Token>(
            Token token, PollModel model, Function<String, Effect<Credentials, AIError>> credentials) {}

    /** {@code start.decode}: a submission response into a token and first status. */
    @FunctionalInterface
    public interface StartDecode<Request, Token> {
        Effect<Started<Token>, AIError> decode(Http.Response response, DecodeContext<Request> context);
    }

    /** {@code start}: the submission step of a queued protocol. */
    public record Start<Request, Token>(
            Prepare<Request> prepare, BodyFrom<Request> bodyFrom, StartDecode<Request, Token> decode) {}

    /** {@code status}/{@code result}: a poll operation addressed by the token. */
    public record Poll<Token, A>(Function<Token, String> path, PollDecode<Token, A> decode) {}

    /** Decodes a poll response with the polling context. */
    @FunctionalInterface
    public interface PollDecode<Token, A> {
        Effect<A, AIError> decode(Http.Response response, PollContext<Token> context);
    }

    /** {@code cancel}: a method and a path addressed by the token. */
    public record Cancel<Token>(String method, Function<Token, String> path) {}

    /**
     * Submit, then poll. {@code start} posts the body to the route endpoint; {@code status}, {@code result} and
     * {@code cancel} are follow-up calls addressed by the token. {@code result} is always its own GET.
     */
    public record Queued<Request, Response, Token>(
            String kind,
            String id,
            String provider,
            List<String> unsupported,
            Schema<Token> token,
            Start<Request, Token> start,
            Poll<Token, Generation.Status> status,
            Poll<Token, Response> result,
            Cancel<Token> cancel) {}

    /** Builds a {@link Queued} from a route identity. */
    public static <Request, Response, Token> Queued<Request, Response, Token> queued(
            Identity route, List<String> unsupported, Schema<Token> token, Start<Request, Token> start,
            Poll<Token, Generation.Status> status, Poll<Token, Response> result, Cancel<Token> cancel) {
        return new Queued<>("queued", route.id(), route.provider(), unsupported, token, start, status, result, cancel);
    }

    /** {@code Mode}: the request is generated whole or streamed. */
    public enum Mode {
        GENERATE("generate"),
        STREAM("stream");

        private final String wire;

        Mode(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** {@code ResponseContext<Request>}: a decode context that also carries the HTTP diagnostics. */
    public record ResponseContext<Request extends Media.MediaRequest<Request>>(DecodeContext<Media.Addressed<Request>> context, HttpContext http) {}

    /** Frames the response bytes into protocol frames. */
    @FunctionalInterface
    public interface Frames<Request extends Media.MediaRequest<Request>, Frame> {
        Stream<Frame, AIError> apply(Stream<byte[], AIError> bytes, DecodeContext<Media.Addressed<Request>> context);
    }

    /** A parser step's new state and the events it produced. */
    public record Step<State, Event>(State state, List<Event> events) {}

    /** {@code step}: advances the state machine by one frame. */
    @FunctionalInterface
    public interface StepFn<State, Frame, Event> {
        Effect<Step<State, Event>, AIError> apply(State state, Frame frame);
    }

    /** {@code finish}: emits the terminal events or fails when the provider stopped early. */
    @FunctionalInterface
    public interface Finish<Request extends Media.MediaRequest<Request>, State, Event> {
        Effect<List<Event>, AIError> apply(State state, ResponseContext<Request> context);
    }

    /**
     * One request whose body is parsed incrementally: {@code frames} then {@code step}* then {@code finish}.
     * {@code generate} and {@code stream} share this state machine; {@code request.mode} selects the body.
     */
    public record Streamed<Request extends Media.MediaRequest<Request>, Event, Frame, State>(
            String kind,
            String id,
            String provider,
            List<String> unsupported,
            BodyFrom<Media.Addressed<Request>> bodyFrom,
            Frames<Request, Frame> frames,
            Supplier<State> initial,
            StepFn<State, Frame, Event> step,
            Finish<Request, State, Event> finish) {}

    /** Builds a {@link Streamed} from a route identity. */
    public static <Request extends Media.MediaRequest<Request>, Event, Frame, State> Streamed<Request, Event, Frame, State> stream(
            Identity route, List<String> unsupported, BodyFrom<Media.Addressed<Request>> bodyFrom,
            Frames<Request, Frame> frames, Supplier<State> initial, StepFn<State, Frame, Event> step,
            Finish<Request, State, Event> finish) {
        return new Streamed<>("stream", route.id(), route.provider(), unsupported, bodyFrom, frames, initial, step,
                finish);
    }

    // ---------------------------------------------------------------------
    // Response helpers
    // ---------------------------------------------------------------------

    /** Reasons a provider can report for a {@code failed} generation; anything unclassified is ProviderInternal. */
    public enum Failure {
        InvalidRequest,
        Authentication,
        RateLimit,
        ProviderInternal
    }

    /** The reason as a Throwable, for records whose cause is a Throwable; other causes are dropped. */
    static Throwable causeOf(Object cause) {
        return cause instanceof Throwable t ? t : null;
    }

    /** The status a job's mapped state names; {@code error} is kept only for a failed job. */
    static Generation.Status statusOf(String state, AIError error) {
        return switch (state) {
            case "running" -> new Generation.Running(null);
            case "completed" -> new Generation.Completed();
            case "failed" -> new Generation.Failed(error);
            case "cancelled" -> new Generation.Cancelled();
            case "expired" -> new Generation.Expired();
            default -> throw new IllegalArgumentException("Unknown job state: " + state);
        };
    }

    /** Maps a failure kind to its typed error with the body and HTTP context. */
    static AIError failureError(Failure failure, String message, String body, HttpContext http) {
        return switch (failure) {
            case InvalidRequest -> new AIError(new InvalidRequestError(message, body, http, null, null, null));
            case Authentication -> new AIError(new AuthenticationError(message, body, http, null));
            case RateLimit -> new AIError(new RateLimitError(message, body, http, null, null, null));
            case ProviderInternal -> new AIError(new ProviderInternalError(message, body, http, null, null));
        };
    }

    /** Maps a provider error code through the protocol's table; missing or unmapped codes are ProviderInternal. */
    public static Failure failure(Map<String, Failure> table, Object code) {
        if (code == null) return Failure.ProviderInternal;
        Failure mapped = table.get(String.valueOf(code));
        return mapped == null ? Failure.ProviderInternal : mapped;
    }

    /** A text body read with its HTTP context, and the error constructors that keep both. */
    public record Text(String body, HttpContext http, String name, String routeId) {

        /** A malformed provider document. */
        public AIError invalid(String message, Object cause) {
            return new AIError(new InvalidProviderOutputError(message, body, http, causeOf(cause), null, routeId));
        }

        /** A generation the provider failed, with its classification defaulting to ProviderInternal. */
        public AIError failed(String message, Failure failure) {
            return failureError(failure == null ? Failure.ProviderInternal : failure, message, body, http);
        }

        /** A moderated result. */
        public AIError contentPolicy(String message) {
            return new AIError(new ContentPolicyError(message, body, http, null));
        }

        /**
         * Maps the provider's job state. An unknown state fails rather than reading as running, which would poll until
         * the deadline. {@code failed} builds the error for a failed job.
         */
        public Effect<Generation.Status, AIError> status(
                Map<String, String> table, String raw, Supplier<AIError> failed) {
            if (!table.containsKey(raw))
                return Effect.fail(invalid(name + " reported an unknown job status: \"" + raw + "\"", null));
            String state = table.get(raw);
            return Effect.succeed(statusOf(state, "failed".equals(state) ? failed.get() : null));
        }

        /** The error {@code result()} fails with for a job that has not completed. */
        public AIError unfinished(Generation.Status status, String id, String detail) {
            if (status instanceof Generation.Failed failed) return failed.error();
            String ended = switch (status.status()) {
                case "running" -> "has not finished; await it before reading the result";
                case "cancelled" -> "was cancelled";
                case "expired" -> "expired";
                default -> "has not finished";
            };
            return new AIError(new JobIncompleteError(
                    name + " generation " + id + " " + ended + (detail == null ? "" : ": " + detail),
                    body, http, null, status.status(), id));
        }
    }

    /** A decoded JSON body: its text output and the decoded value. */
    public record Decoded<A>(Text output, A value) {}

    /**
     * The identity of one protocol: its route id, display name and provider, with the decoders and errors that carry
     * them. Upstream {@code identity(...)}.
     */
    public static final class Identity {
        private final String id;
        private final String name;
        private final String provider;

        private Identity(String id, String name, String provider) {
            this.id = id;
            this.name = name;
            this.provider = provider;
        }

        /** {@code identity({id, name, provider})}. */
        public static Identity of(String id, String name, String provider) {
            return new Identity(id, name, provider);
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public String provider() {
            return provider;
        }

        /** Reads a text body while retaining the payload and HTTP context on every downstream error. */
        public Effect<Text, AIError> text(Http.Response response) {
            return Effect.fn(() -> {
                HttpContext http = ExecutorService.responseHttp(response);
                String body = Eff.await(ExecutorService.responseText(response));
                return new Text(body, http, name, id);
            });
        }

        /** Reads and Schema-decodes a JSON body. Decode failures keep the raw body as {@code reason.body}. */
        public <A> Function<Http.Response, Effect<Decoded<A>, AIError>> decodeJson(Schema<A> schema) {
            return response -> Effect.fn(() -> {
                Text output = Eff.await(text(response));
                A value = Eff.await(decodeText(schema, output).mapError(cause ->
                        output.invalid(name + " returned an invalid response", cause)));
                return new Decoded<>(output, value);
            });
        }

        private <A> Effect<A, Object> decodeText(Schema<A> schema, Text output) {
            return effect4j.Schema.decodeUnknownEffect(effect4j.Schema.fromJsonString(schema), output.body())
                    .mapError(cause -> (Object) cause);
        }

        /** Reads a raw binary body, for providers that answer with the media bytes themselves. */
        public Effect<byte[], AIError> bytes(Http.Response response) {
            return ExecutorService.responseBytes(response);
        }

        /** Decodes a submission response into the token and first status. */
        public <A, Token> Function<Http.Response, Effect<Started<Token>, AIError>> decodeStarted(
                Schema<A> schema, Function<A, Started<Token>> started) {
            Function<Http.Response, Effect<Decoded<A>, AIError>> decode = decodeJson(schema);
            return response -> decode.apply(response).map(output -> started.apply(output.value()));
        }

        /** Schema-decodes one JSON stream frame. Decode failures keep the frame as {@code reason.body}. */
        public <A> Function<String, Effect<A, AIError>> decodeFrame(Schema<A> schema) {
            return frame -> effect4j.Schema.decodeUnknownEffect(effect4j.Schema.fromJsonString(schema), frame)
                    .mapError(cause -> frameError(name + " sent an invalid stream event", frame, cause));
        }

        /** A stream-time failure; the frame stays on {@code reason.body}. */
        public AIError frameError(String message, String body, Object cause) {
            return new AIError(new InvalidProviderOutputError(message, body, null, causeOf(cause), null, id));
        }

        /** The error a stream reports when the provider stopped before completing. */
        public AIError incomplete() {
            return new AIError(new InvalidProviderOutputError(
                    "The provider response ended unexpectedly.", null, null, null, "incomplete-stream", id));
        }

        /** The error an operation the protocol does not support fails with. */
        public AIError unsupported(String operation, String message) {
            return new AIError(new UnsupportedOperationError(message, null, null, null, operation, provider, id));
        }
    }

    /** Mirrors the TS {@code identity} call: id, name and provider. */
    public static Identity identity(String id, String name, String provider) {
        return Identity.of(id, name, provider);
    }

    /**
     * A {@code url} asset whose provider-declared retention window starts now. Media is referenced by its opencode.ai
     * name because the route package has its own Media class.
     */
    public static Effect<opencode.ai.Media.Asset, AIError> expiringUrl(
            String url, Duration retention, opencode.ai.Media.AssetOptions options) {
        return Effect.sync(() -> opencode.ai.Media.from(
                new opencode.ai.Media.UrlSource(url, null, System.currentTimeMillis() + retention.toMillis()), options));
    }
}
