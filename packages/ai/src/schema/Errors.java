package opencode.ai.schema;

import effect4j.Schema;
import effect4j.Tagged;
import effect4j.schema.TaggedErr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.utils.ProviderCodes;
import opencode.schema.Tool;

/**
 * Upstream {@code ai/src/schema/errors.ts}.
 *
 * <p>TS tagged-error classes become records (for reasons carried inside {@link AIError}) or {@link RuntimeException}
 * subclasses (errors thrown synchronously). Each keeps the upstream {@code _tag}. Optional TS fields are nullable.
 * {@code ToolFailure} (TS {@code class ToolFailure extends Tool.Error}) is the {@link #toolFailure} factory, which
 * builds the {@code Tool.Error} tagged error from {@code opencode.schema.Tool}. Numeric millisecond/token fields are
 * {@code Long}.
 */
public final class Errors {
    private Errors() {}

    public static final Schema<Object> ProviderFailureClassification =
            Schema.literals("context-overflow", "payload-too-large", "media-limit", "invalid-reasoning");

    public static final Schema<Object> TransportType = Schema.literals("http", "websocket");
    public static final Schema<Object> TransportOperation = Schema.literals("request", "read", "write");

    /** TS {@code HttpContext}: a failed or observed HTTP exchange. */
    public record HttpContext(String url, long status, Map<String, String> headers) implements Schema.Codec {}

    /** TS {@code HttpRateLimitDetails}: retry and rate-limit headers; null fields are undefined. */
    public record HttpRateLimitDetails(
            Long retryAfterMs, Map<String, String> limit, Map<String, String> remaining, Map<String, String> reset)
            implements Schema.Codec {}

    /** TS {@code ReasonFields} is shared by every reason: {@code message}, {@code body}, {@code http}, {@code cause}. */
    public sealed interface AIErrorReason extends Tagged
            permits InvalidRequestError, UnsupportedOperationError, AuthenticationError, RateLimitError,
                    QuotaExceededError, ContentPolicyError, ProviderInternalError, TransportError,
                    InvalidProviderOutputError, UnknownProviderError, TimeoutError, AnswerCutOffError,
                    JobIncompleteError {
        String message();

        String body();

        HttpContext http();

        Throwable cause();
    }

    public record InvalidRequestError(
            String message, String body, HttpContext http, Throwable cause,
            String parameter, String classification)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "InvalidRequest";
        }
    }

    /** A caller-requested operation the selected route does not implement. Detected before any network I/O. */
    public record UnsupportedOperationError(
            String message, String body, HttpContext http, Throwable cause,
            String operation, String provider, String route)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "UnsupportedOperation";
        }
    }

    /** Provider settings missing, conflicting or unsupported. Thrown synchronously, so not an {@link AIErrorReason}. */
    public static final class ProviderConfigurationError extends RuntimeException implements Tagged {
        private final String provider;

        public ProviderConfigurationError(String provider, String message) {
            super(message);
            this.provider = provider;
        }

        public String provider() {
            return provider;
        }

        @Override
        public String _tag() {
            return "ProviderConfiguration";
        }
    }

    public record AuthenticationError(String message, String body, HttpContext http, Throwable cause)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "Authentication";
        }
    }

    public record RateLimitError(
            String message, String body, HttpContext http, Throwable cause,
            Long retryAfterMs, HttpRateLimitDetails rateLimit)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "RateLimit";
        }
    }

    public record QuotaExceededError(
            String message, String body, HttpContext http, Throwable cause, Long retryAfterMs)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "QuotaExceeded";
        }
    }

    public record ContentPolicyError(String message, String body, HttpContext http, Throwable cause)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "ContentPolicy";
        }
    }

    public record ProviderInternalError(
            String message, String body, HttpContext http, Throwable cause, Long retryAfterMs)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "ProviderInternal";
        }
    }

    /** Transport failure. {@code transport}, {@code operation}, {@code phase}, {@code delivery}, {@code recovery} and {@code timeout} are the TS literal unions as strings. */
    public record TransportError(
            String message, String body, HttpContext http, Throwable cause,
            String transport, String operation, String code, String url,
            String phase, String delivery, String recovery, String timeout)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "Transport";
        }
    }

    public record InvalidProviderOutputError(
            String message, String body, HttpContext http, Throwable cause,
            String classification, String route)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "InvalidProviderOutput";
        }
    }

    public record UnknownProviderError(String message, String body, HttpContext http, Throwable cause)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "UnknownProvider";
        }
    }

    /** A caller-supplied deadline elapsed: {@code generate} polled a job past its {@code Poll.timeout}. */
    public record TimeoutError(String message, String body, HttpContext http, Throwable cause, Long timeoutMs)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "Timeout";
        }
    }

    /** The model stopped before finishing its answer (output limit or content filter). */
    public record AnswerCutOffError(
            String message, String body, HttpContext http, Throwable cause,
            String stop, String partial, String raw, String detail, Long maxTokens)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "AnswerCutOff";
        }
    }

    /** {@code result()} read a queued job that is still running, or was cancelled or expired. */
    public record JobIncompleteError(
            String message, String body, HttpContext http, Throwable cause, String state, String jobId)
            implements AIErrorReason {
        @Override
        public String _tag() {
            return "JobIncomplete";
        }
    }

    /** Fields of a failure the provider reported. */
    public record ProviderReport(Long status, String code) {}

    /** What {@code ai.text} received before the model stopped early. */
    public record CutOff(String partial, String raw, String detail) {}

    /** TS {@code TimeoutScope}. */
    public enum TimeoutScope {
        HEADERS("headers"),
        CHUNK("chunk"),
        TOTAL("total"),
        POLL("poll");

        private final String wire;

        TimeoutScope(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /**
     * TS {@code AIErrorDetails}: what went wrong as plain data, discriminated by {@link #kind()}. Read from
     * {@link AIError#reason()}, which keeps every detail.
     */
    public sealed interface AIErrorDetails {
        String kind();

        record RateLimit(Long status, String code, Long retryAfterMs) implements AIErrorDetails {
            public String kind() { return "rate-limit"; }
        }

        record QuotaExceeded(Long status, String code, Long retryAfterMs) implements AIErrorDetails {
            public String kind() { return "quota-exceeded"; }
        }

        record ContextOverflow(Long status, String code) implements AIErrorDetails {
            public String kind() { return "context-overflow"; }
        }

        record PayloadTooLarge(Long status, String code) implements AIErrorDetails {
            public String kind() { return "payload-too-large"; }
        }

        record MediaLimit(Long status, String code) implements AIErrorDetails {
            public String kind() { return "media-limit"; }
        }

        record InvalidReasoning(Long status, String code) implements AIErrorDetails {
            public String kind() { return "invalid-reasoning"; }
        }

        record InvalidRequest(Long status, String code, String parameter) implements AIErrorDetails {
            public String kind() { return "invalid-request"; }
        }

        record Auth(Long status, String code) implements AIErrorDetails {
            public String kind() { return "auth"; }
        }

        /** {@code partial}, {@code raw} and {@code detail} are present only when a cut-off answer carried them. */
        record ContentFilter(Long status, String code, String partial, String raw, String detail)
                implements AIErrorDetails {
            public String kind() { return "content-filter"; }
        }

        record OutputLimit(String partial, String raw, String detail, Long maxTokens) implements AIErrorDetails {
            public String kind() { return "output-limit"; }
        }

        record Provider(Long status, String code, Long retryAfterMs) implements AIErrorDetails {
            public String kind() { return "provider"; }
        }

        record InvalidOutput(Long status, String code, String route) implements AIErrorDetails {
            public String kind() { return "invalid-output"; }
        }

        /** {@code scope} is null when the transport timed out on its own rather than at one of the executor's limits. */
        record Timeout(TimeoutScope scope, Long timeoutMs) implements AIErrorDetails {
            public String kind() { return "timeout"; }
        }

        record Network(String code) implements AIErrorDetails {
            public String kind() { return "network"; }
        }

        record Unsupported(String operation) implements AIErrorDetails {
            public String kind() { return "unsupported"; }
        }

        record JobIncomplete(String state, String jobId) implements AIErrorDetails {
            public String kind() { return "job-incomplete"; }
        }
    }

    /**
     * TS {@code class AIError extends Schema.TaggedError("AI.Error")({ reason })}. {@code partial} is the response that
     * arrived before the failure; it is not part of the schema.
     */
    public static final class AIError extends RuntimeException implements Tagged {
        private final AIErrorReason reason;
        private final TextResponse partial;

        public AIError(AIErrorReason reason) {
            this(reason, null);
        }

        public AIError(AIErrorReason reason, TextResponse partial) {
            super(reason.message(), reason.cause());
            this.reason = reason;
            this.partial = partial;
        }

        @Override
        public String _tag() {
            return "AI.Error";
        }

        public AIErrorReason reason() {
            return reason;
        }

        public TextResponse partial() {
            return partial;
        }

        /** Upstream {@code override readonly cause = this.reason}: the reason itself (getCause is the native cause). */
        public AIErrorReason cause() {
            return reason;
        }

        @Override
        public String getMessage() {
            return reason.message();
        }

        /** HTTP status of the failed response, when the failure came from one. */
        public Long status() {
            return reason.http() == null ? null : reason.http().status();
        }

        /** The provider's error code from the body or {@code x-amzn-errortype}, or the transport's system code. */
        public String code() {
            if (reason instanceof TransportError t && t.code() != null) return t.code();
            List<String> codes = new ArrayList<>();
            if (reason.body() != null) codes.addAll(ProviderCodes.providerCodes(reason.body()));
            if (reason.http() != null) {
                codes.addAll(ProviderCodes.awsErrorType(reason.http().headers().get("x-amzn-errortype")));
            }
            return codes.isEmpty() ? null : codes.get(0);
        }

        /** Delay the provider asked for before retrying, from {@code retry-after} style headers. */
        public Long retryAfterMs() {
            if (reason instanceof RateLimitError r) {
                return r.retryAfterMs() != null ? r.retryAfterMs()
                        : (r.rateLimit() == null ? null : r.rateLimit().retryAfterMs());
            }
            if (reason instanceof QuotaExceededError q) return q.retryAfterMs();
            if (reason instanceof ProviderInternalError p) return p.retryAfterMs();
            return null;
        }

        /** The provider's {@code x-should-retry} answer for a failed response; null when absent or on success. */
        public Boolean retryHint() {
            HttpContext http = reason.http();
            if (http == null || http.status() < 400) return null;
            String header = http.headers().get("x-should-retry");
            if ("true".equals(header)) return true;
            if ("false".equals(header)) return false;
            return null;
        }

        /** What went wrong, as plain data discriminated by {@code kind}. */
        public AIErrorDetails details() {
            Long status = status();
            String code = code();
            return switch (reason) {
                case RateLimitError r -> new AIErrorDetails.RateLimit(status, code, retryAfterMs());
                case QuotaExceededError q -> new AIErrorDetails.QuotaExceeded(status, code, retryAfterMs());
                case InvalidRequestError i -> switch (String.valueOf(i.classification())) {
                    case "context-overflow" -> new AIErrorDetails.ContextOverflow(status, code);
                    case "payload-too-large" -> new AIErrorDetails.PayloadTooLarge(status, code);
                    case "media-limit" -> new AIErrorDetails.MediaLimit(status, code);
                    case "invalid-reasoning" -> new AIErrorDetails.InvalidReasoning(status, code);
                    default -> new AIErrorDetails.InvalidRequest(status, code, i.parameter());
                };
                case AuthenticationError a -> new AIErrorDetails.Auth(status, code);
                case ContentPolicyError c -> new AIErrorDetails.ContentFilter(status, code, null, null, null);
                case ProviderInternalError p -> new AIErrorDetails.Provider(status, code, retryAfterMs());
                // A stream that ended early may finish when sent again; output that doesn't decode won't.
                case InvalidProviderOutputError o -> "incomplete-stream".equals(o.classification())
                        ? new AIErrorDetails.Provider(status, code, null)
                        : new AIErrorDetails.InvalidOutput(status, code, o.route());
                case UnknownProviderError u -> new AIErrorDetails.Provider(status, code, null);
                case TimeoutError t -> new AIErrorDetails.Timeout(TimeoutScope.POLL, t.timeoutMs());
                // The executor reports its request and response deadlines as a transport failure with code Timeout.
                case TransportError t -> "Timeout".equals(t.code())
                        ? new AIErrorDetails.Timeout(
                                t.timeout() == null ? null : TimeoutScope.valueOf(t.timeout().toUpperCase()), null)
                        : new AIErrorDetails.Network(code);
                case UnsupportedOperationError u -> new AIErrorDetails.Unsupported(u.operation());
                case AnswerCutOffError a -> "output-limit".equals(a.stop())
                        ? new AIErrorDetails.OutputLimit(a.partial(), a.raw(), a.detail(), a.maxTokens())
                        : new AIErrorDetails.ContentFilter(status, code, a.partial(), a.raw(), a.detail());
                case JobIncompleteError j -> new AIErrorDetails.JobIncomplete(j.state(), j.jobId());
            };
        }

        /** Whether the request is longer than the model's context window. */
        public boolean isContextOverflow() {
            return reason instanceof InvalidRequestError i && "context-overflow".equals(i.classification());
        }

        /**
         * Whether a failed call may succeed when sent again. Callers decide which calls are safe to repeat.
         */
        public boolean isRetryable() {
            Boolean hint = retryHint();
            if (hint != null) return hint;
            return switch (reason) {
                case RateLimitError r -> true;
                case ProviderInternalError p -> true;
                // A WebSocket acknowledgment marks delivery accepted before model output may exist; read failures can
                // still recover.
                case TransportError t -> !"rejected".equals(t.delivery())
                        && (!"accepted".equals(t.delivery()) || "read".equals(t.operation()));
                case InvalidProviderOutputError o -> "incomplete-stream".equals(o.classification());
                // Unrecognized failures retry: transient failures arrive in shapes no classifier anticipates.
                case UnknownProviderError u -> true;
                case AuthenticationError a -> false;
                case QuotaExceededError q -> false;
                case ContentPolicyError c -> false;
                case InvalidRequestError i -> false;
                case UnsupportedOperationError u -> false;
                case TimeoutError t -> false;
                case AnswerCutOffError a -> false;
                case JobIncompleteError j -> false;
            };
        }
    }

    /** Whether {@code error} is an {@link AIError} that may succeed when sent again. */
    public static boolean isRetryable(Object error) {
        return error instanceof AIError e && e.isRetryable();
    }

    /** Whether {@code error} is an {@link AIError} for a request longer than the model's context window. */
    public static boolean isContextOverflow(Object error) {
        return error instanceof AIError e && e.isContextOverflow();
    }

    /** Return {@code error} with {@code partial} attached, or unchanged when there is no partial output. */
    public static AIError withPartial(AIError error, TextResponse partial) {
        return partial == null ? error : new AIError(error.reason(), partial);
    }

    /**
     * TS {@code class ToolFailure extends Tool.Error {}}: the failure type for tool execute handlers. The runtime
     * surfaces it as a tool-result of type error; any other failure is a defect.
     */
    public static TaggedErr toolFailure(String message) {
        return Tool.error(message);
    }
}
