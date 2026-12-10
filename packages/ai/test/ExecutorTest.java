package opencode.ai.route;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream packages/ai/test/executor.test.ts. Cases keep their upstream titles; bodies are pending.
 */
class ExecutorTest {
    @Nested
    @DisplayName("RequestExecutor")
    class RequestExecutorSuite {
        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves externally captured HTTP errors without inventing response context")
        void preservesExternallyCapturedHTTPErrorsWithoutInventingResponseContext() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("classifies AWS modeled errors from every restJson1 identity location")
        void classifiesAWSModeledErrorsFromEveryRestJson1IdentityLocation() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("retains the original body-read failure on an HTTP status error")
        void retainsTheOriginalBodyReadFailureOnAnHTTPStatusError() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("parses response body failures at the executor seam")
        void parsesResponseBodyFailuresAtTheExecutorSeam() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("unwraps native transport failure causes")
        void unwrapsNativeTransportFailureCauses() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("reports a connection lost mid-stream through middleware that re-wraps the body")
        void reportsAConnectionLostMidStreamThroughMiddlewareThatReWrapsTheBody() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not report a body read failure without a native cause as a decode error")
        void doesNotReportABodyReadFailureWithoutANativeCauseAsADecodeError() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves middleware error messages")
        void preservesMiddlewareErrorMessages() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("reports the request sent by middleware")
        void reportsTheRequestSentByMiddleware() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("runs shared middleware outside per-call middleware")
        void runsSharedMiddlewareOutsidePerCallMiddleware() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("runs scoped middleware between shared and per-call middleware, outer scopes first")
        void runsScopedMiddlewareBetweenSharedAndPerCallMiddlewareOuterScopesFirst() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("shows the HttpClient a request's client certificate through AI.CurrentTls")
        void showsTheHttpClientARequestSClientCertificateThroughAICurrentTls() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("applies scoped middleware to a stream and to requests sent through a per-request fetch")
        void appliesScopedMiddlewareToAStreamAndToRequestsSentThroughAPerRequestFetch() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("doesn't wrap a request that scoped middleware sends itself")
        void doesnTWrapARequestThatScopedMiddlewareSendsItself() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("classifies context overflow responses")
        void classifiesContextOverflowResponses() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("classifies generic HTTP 413 payload errors")
        void classifiesGenericHTTP413PayloadErrors() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("classifies Anthropic request_too_large as payload too large")
        void classifiesAnthropicRequestTooLargeAsPayloadTooLarge() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not classify ordinary invalid requests as context overflow")
        void doesNotClassifyOrdinaryInvalidRequestsAsContextOverflow() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("shows unrecognized provider error bodies")
        void showsUnrecognizedProviderErrorBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("shows messages from common provider error layouts")
        void showsMessagesFromCommonProviderErrorLayouts() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("truncates long unrecognized provider error bodies")
        void truncatesLongUnrecognizedProviderErrorBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("shows the request method and URL without its query for empty error bodies")
        void showsTheRequestMethodAndURLWithoutItsQueryForEmptyErrorBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("keeps provider error bodies without the request URL")
        void keepsProviderErrorBodiesWithoutTheRequestURL() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not show HTML error pages")
        void doesNotShowHTMLErrorPages() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves structured provider messages from large error bodies")
        void preservesStructuredProviderMessagesFromLargeErrorBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("shows the body when structured provider messages are empty")
        void showsTheBodyWhenStructuredProviderMessagesAreEmpty() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("classifies provider rate limits hidden behind HTTP 400")
        void classifiesProviderRateLimitsHiddenBehindHTTP400() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not let server codes override a 4xx rejection")
        void doesNotLetServerCodesOverrideA4xxRejection() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("returns complete diagnostics for rate limits")
        void returnsCompleteDiagnosticsForRateLimits() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves configured header names in diagnostics")
        void preservesConfiguredHeaderNamesInDiagnostics() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("extracts OpenAI-style rate-limit diagnostics")
        void extractsOpenAIStyleRateLimitDiagnostics() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("extracts Anthropic-style rate-limit diagnostics")
        void extractsAnthropicStyleRateLimitDiagnostics() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("returns provider status failures without retrying")
        void returnsProviderStatusFailuresWithoutRetrying() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("marks 504 and 529 status responses as provider-internal")
        void marks504And529StatusResponsesAsProviderInternal() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves large authentication error bodies")
        void preservesLargeAuthenticationErrorBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves response body fields")
        void preservesResponseBodyFields() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves echoed request values in response bodies")
        void preservesEchoedRequestValuesInResponseBodies() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not re-execute after a successful response reaches stream parsing")
        void doesNotReExecuteAfterASuccessfulResponseReachesStreamParsing() {
            // Body pending translation; see @Disabled reason.
        }

    }

    @Nested
    @DisplayName("WebSocket channel execution")
    class WebSocketChannelExecutionSuite {
        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves close reasons and native event causes without fabricated HTTP metadata")
        void preservesCloseReasonsAndNativeEventCausesWithoutFabricatedHTTPMetadata() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves opening event errors and native send exceptions")
        void preservesOpeningEventErrorsAndNativeSendExceptions() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("preserves raw driver failures and known upgrade metadata")
        void preservesRawDriverFailuresAndKnownUpgradeMetadata() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("retains diagnostic fields when annotating transport delivery")
        void retainsDiagnosticFieldsWhenAnnotatingTransportDelivery() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("runs a channel driver through the direct executor")
        void runsAChannelDriverThroughTheDirectExecutor() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("rejects a closed socket before attempting to send")
        void rejectsAClosedSocketBeforeAttemptingToSend() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("uses HTTP when no per-call WebSocket executor is provided")
        void usesHTTPWhenNoPerCallWebSocketExecutorIsProvided() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("commits channel execution only after complete consumption")
        void commitsChannelExecutionOnlyAfterCompleteConsumption() {
            // Body pending translation; see @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/route/transport/http.ts, ai/src/schema/errors.ts, ai/src/provider-error.ts")
        @DisplayName("does not commit interrupted channel execution")
        void doesNotCommitInterruptedChannelExecution() {
            // Body pending translation; see @Disabled reason.
        }

    }

}
