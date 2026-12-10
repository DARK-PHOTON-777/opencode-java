package opencode.ai;

import static effect4j.test.Expect.expect;
import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Tagged;
import java.util.List;
import java.util.Map;
import opencode.ai.ProviderError.ProviderFailure;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/provider-error.test.ts (59 cases, four describe groups). */
class ProviderErrorTest {

    static ProviderFailure failure(String message) {
        return new ProviderFailure(message);
    }

    static Errors.AIErrorReason classify(ProviderFailure input) {
        return ProviderError.classifyProviderFailure(input);
    }

    static String bodyOf(Object reason) {
        return ((Errors.AIErrorReason) reason).body();
    }

    static String tag(Object reason) {
        return ((Tagged) reason)._tag();
    }

    /** `reason.classification` for an InvalidRequest, else undefined. */
    static String classification(Object reason) {
        return reason instanceof Errors.InvalidRequestError r ? r.classification() : null;
    }

    /** `reason._tag === "InvalidRequest" ? reason.classification : reason._tag`. */
    static String classificationOrTag(Object reason) {
        return reason instanceof Errors.InvalidRequestError r ? r.classification() : tag(reason);
    }

    static Errors.HttpContext http(String url, int status, Map<String, String> headers) {
        return new Errors.HttpContext(url, status, headers);
    }

    static Errors.RateLimitError rateLimit(String message, Errors.HttpContext http, long retryAfterMs) {
        return new Errors.RateLimitError(message, null, http, null, retryAfterMs, null);
    }

    static Errors.TransportError transport(String message, String transport, String operation, String code) {
        return new Errors.TransportError(message, null, null, null, transport, operation, code, null, null, null, null, null);
    }

    static Errors.TimeoutError timeout(String message, long timeoutMs) {
        return new Errors.TimeoutError(message, null, null, null, timeoutMs);
    }

    static Errors.HttpContext httpHeaders(Map<String, String> headers) {
        return http("https://api.test/v1", 404, headers);
    }

    static void assertInvalid(Object reason, String classification) {
        assertThat(tag(reason)).isEqualTo("InvalidRequest");
        assertThat(classification(reason)).isEqualTo(classification);
    }

    @Nested
    @DisplayName("provider error classification")
    class Classification {

        @Test
        @DisplayName("classifies provider token limit messages as context overflow")
        void classifiesProviderTokenLimitMessagesAsContextOverflow() {
            var messages = List.of(
                    "tokens in request more than max tokens allowed",
                    "Requested token count exceeds the model's maximum context length of 131072 tokens.",
                    "Requested input length 600010 exceeds maximum input length 131071",
                    "Input length (265330) exceeds model's maximum context length (262144).",
                    "Input length 131393 exceeds the maximum allowed input length of 131040 tokens.",
                    "The input (516368 tokens) is longer than the model's context length (262144 tokens).",
                    "The input is longer than the model's context length trace_id: 39d8c3a5c6c91dbc8dd9055f0b37e084",
                    "Prompt has 5,958,968 tokens, but the configured context size is 256,000 tokens",
                    "Range of input length should be [1, 129024]",
                    "Too many tokens",
                    "Input validation error: `inputs` tokens + `max_new_tokens` must be <= 131073. Given: 600035 `inputs` tokens and 16 `max_new_tokens`",
                    "Token limit exceeded",
                    "Prompt exceeds max length",
                    "The input is too long for the selected model.",
                    "This text request is too large for the model's configured input limit.",
                    "[400003] Input tokens exceed the model context limit.",
                    "The number of input tokens exceeds the model's context limit.",
                    // LiteLLM's own check, before it calls the model.
                    "litellm.ContextWindowExceededError: litellm.BadRequestError: litellm._pre_call_checks: Context Window exceeded for given call. No models have context window large enough for this call.");

            expect(messages.stream().allMatch(ProviderError::isContextOverflowMessage)).toBe(true);
        }

        @Test
        @DisplayName("classifies Tencent's 400003 passed through OpenCode Go as context overflow")
        void classifiesTencent400003() {
            String go = """
                    {"error":{"type":"server_error","message":"Upstream request failed: [400003] Input tokens exceed the model context limit."}}""";
            assertInvalid(classify(failure("Upstream request failed: [400003] Input tokens exceed the model context limit.")
                    .status(400).rawBody(go)), "context-overflow");
        }

        @Test
        @DisplayName("classifies Anthropic request_too_large as payload-too-large")
        void classifiesAnthropicRequestTooLarge() {
            assertInvalid(classify(failure("{\"error\":{\"type\":\"request_too_large\",\"message\":\"Request exceeds the maximum size\"}}")
                    .status(400)), "payload-too-large");
            expect(ProviderError.isContextOverflowMessage("413 status code (no body)")).toBe(true);
        }

        @Test
        @DisplayName("classifies generic request size failures separately from context overflow")
        void classifiesGenericRequestSizeFailures() {
            assertInvalid(classify(failure("request too large").status(413)), "payload-too-large");
            assertInvalid(classify(failure("upstream request entity too large").status(502)), "payload-too-large");
        }

        @Test
        @DisplayName("classifies HTTP 400 request byte limits and oversized 413 TPM requests as payload-too-large")
        void classifiesByteLimits() {
            assertInvalid(classify(failure("Upstream request failed: [invalid_request_error] decoded body exceeds 50331648 bytes")
                    .status(400)), "payload-too-large");
            assertInvalid(classify(failure("The message size (30037042 bytes) exceeds 30.000MB limit.").status(400)),
                    "payload-too-large");
            assertInvalid(classify(failure("request body too large, must be less than 20MB").status(400)),
                    "payload-too-large");
            assertInvalid(classify(failure("Request size exceeds the limit of 20MB").status(400)), "payload-too-large");
            assertInvalid(classify(failure(
                            "Request bodies must be at most 64 MiB. Please reduce the length of the messages or attachments.")
                    .rawBody("""
                            {"error":{"type":"invalid_request_error","code":"context_length_exceeded","message":"Request bodies must be at most 64 MiB. Please reduce the length of the messages or attachments."}}""")
                    .status(413)), "payload-too-large");
            assertInvalid(classify(failure("Request exceeds the maximum size").status(400)), "payload-too-large");

            // Single-request Groq 413 TPM ("Requested > Limit") cannot succeed by waiting; keep as payload-too-large so compaction recovers.
            assertInvalid(classify(failure(
                            "Request too large for model `qwen/qwen3.8-27b` on input tokens per minute (ITPM): Limit 7000, Requested 7362, please reduce your message size and try again.")
                    .status(413)), "payload-too-large");
        }

        @Test
        @DisplayName("classifies Copilot's 408 user_request_timeout as payload-too-large but keeps plain 408s retryable")
        void classifiesCopilotTimeout() {
            String message = "Timed out reading request body. Try again, or use a smaller request size.";
            String rawBody = "{\"error\":{\"message\":\"" + message + "\",\"code\":\"user_request_timeout\"}}";
            assertInvalid(classify(failure(message).rawBody(rawBody).status(408)), "payload-too-large");
            assertInvalid(classify(failure("Request Timeout").rawBody(
                            "{\"error\":{\"message\":\"Request Timeout\",\"code\":\"user_request_timeout\"}}").status(408)),
                    "payload-too-large");
            assertInvalid(classify(failure(message).status(408)), "payload-too-large");
            assertThat(classify(failure("Request Timeout").status(408))).isInstanceOf(Errors.ProviderInternalError.class);
        }

        @Test
        @DisplayName("classifies media count limit rejections without matching single-file or generation limits")
        void classifiesMediaCountLimits() {
            var mediaFailures = List.of(
                    "Invalid data for image - reason too many images in request (max 32)",
                    "Too many images in request: 35 > 30",
                    "Upstream request failed: [invalid_request_error] request contains 52 images, exceeding the maximum of 50 allowed per request",
                    "Total number of images exceeds the maximum allowed of 20.",
                    "At most 8 image(s) may be provided in one prompt.",
                    "Upstream request failed: [invalid_parameter] Image count exceeds limit: 101 (max: 100)",
                    "Exceeded maximum number of images (50) allowed in the request.",
                    "Upstream request failed: [invalid_request_error] .messages[24]: Too many images: max 600 images per request, got 601",
                    "The request failed because the number of the input image (54) exceeds the limit (50).",
                    "Upstream request failed: [bad_request] This turn adds 111 images; this model takes at most 4 new images per turn.",
                    "Upstream request failed: [invalid_request_error] Too many PDFs in request: 6 > 3",
                    "Upstream request failed: [too_many_videos] A request may include one video, earlier messages included.",
                    "Too much media: 0 document pages + 102 images > 100",
                    "too many images and documents: 104 + 1 > 100",
                    "too much media");
            for (String message : mediaFailures) {
                assertInvalid(classify(failure(message).status(400)), "media-limit");
            }

            var nonMediaCount = List.of(
                    "PDF has 501 pages, which exceeds the 100-page limit.",
                    "Image total pixels exceeds maximum allowed size (5242880px), actual: 5529600px",
                    "The image you provided requires 47628 patches after processing, exceeding the limit of 30000.",
                    "messages.12.content.1.image.source.base64: image exceeds 10 MB maximum",
                    "Image exceeds the maximum image size of 5MB",
                    "image exceeds the maximum allowed image dimensions of 8000x8000 pixels",
                    "The number of image tokens (9000) exceeds the maximum allowed",
                    "too many PDF pages: max 100",
                    "You've reached your image generation limit.",
                    "You have reached your daily limit of 10 images.",
                    "Model supports at most 8192 output tokens");
            for (String message : nonMediaCount) {
                assertThat(classification(classify(failure(message).status(400)))).isNotEqualTo("media-limit");
            }
        }

        @Test
        @DisplayName("does not classify rate limits as context overflow")
        void doesNotClassifyRateLimitsAsContextOverflow() {
            var messages = List.of(
                    "Throttling error: Too many tokens, please wait before trying again.",
                    "Rate limit exceeded, please retry after 30 seconds.",
                    "Too many requests. Please slow down.");
            expect(messages.stream().anyMatch(ProviderError::isContextOverflowMessage)).toBe(false);
        }

        @Test
        @DisplayName("classifies V1 plain-text rate limit fallbacks")
        void classifiesV1PlainTextRateLimitFallbacks() {
            assertThat(List.of(
                            "Request rate increased too quickly",
                            "Rate limit exceeded, please try again later",
                            "Too many requests, please slow down").stream()
                    .map(message -> tag(classify(failure(message))))
                    .toList())
                    .containsExactly("RateLimit", "RateLimit", "RateLimit");
        }

        @Test
        @DisplayName("classifies V1 JSON rate limit fallbacks")
        void classifiesV1JsonRateLimitFallbacks() {
            assertThat(List.of(
                            "{\"type\":\"error\",\"error\":{\"type\":\"too_many_requests\"}}",
                            "{\"type\":\"error\",\"error\":{\"code\":\"rate_limit_exceeded\"}}",
                            "{\"code\":\"bad_request\",\"error\":{\"code\":\"rate_limit_exceeded\"}}",
                            "{\"type\":\"error\",\"error\":{\"code\":\"unknown\",\"type\":\"too_many_requests\"}}").stream()
                    .map(message -> tag(classify(failure(message))))
                    .toList())
                    .containsExactly("RateLimit", "RateLimit", "RateLimit", "RateLimit");
        }

        @Test
        @DisplayName("classifies V1 overloaded provider codes")
        void classifiesV1OverloadedProviderCodes() {
            assertThat(List.of(
                            "{\"code\":\"resource_exhausted\"}",
                            "{\"code\":\"service_unavailable\"}",
                            "{\"code\":\"slow_down\"}").stream()
                    .map(message -> tag(classify(failure(message))))
                    .toList())
                    .containsExactly("ProviderInternal", "ProviderInternal", "ProviderInternal");
        }

        @Test
        @DisplayName("classifies retryable server messages as provider internal")
        void classifiesRetryableServerMessages() {
            String message = "The model is currently at capacity due to high demand. Please try again in a few minutes, or use a higher service tier for priority processing.";
            var messages = List.of(
                    message,
                    "Try again",
                    "Please retry your request shortly.",
                    "You can retry the request.",
                    "Try your request again.",
                    "The service is temporarily at capacity.",
                    "The model is overloaded.",
                    "Service unavailable",
                    "Internal server error",
                    "The server is busy.",
                    "Provider returned error",
                    "Provider returned an error",
                    "ResourceExhausted",
                    "Upstream connection failed",
                    "Exceeded request buffer limit while retrying upstream");
            assertThat(messages.stream().map(m -> tag(classify(failure(m)))).toList())
                    .isEqualTo(messages.stream().map(m -> "ProviderInternal").toList());
            assertThat(tag(classify(failure("Provider request failed").rawBody("Please try again later.")))).isEqualTo("ProviderInternal");
        }

        @Test
        @DisplayName("prioritizes specific failures over retryable server text")
        void prioritizesSpecificFailures() {
            assertThat(List.of(
                            classify(failure("Invalid credentials, try again").status(401)),
                            classify(failure("Quota exceeded, try again").status(429)),
                            classify(failure("Rate limit exceeded, try again")),
                            classify(failure("Upstream request failed: validation failed").status(400)),
                            classify(failure("Try again").status(200)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("Authentication", "QuotaExceeded", "RateLimit", "InvalidRequest", "ProviderInternal");
        }

        @Test
        @DisplayName("classifies Azure content filter rejections by their structured codes")
        void classifiesAzureContentFilter() {
            String message = "The response was filtered";
            String azure = """
                    {"error":{"message":"The response was filtered","type":null,"param":"prompt","code":"content_filter","status":400,"innererror":{"code":"ResponsibleAIPolicyViolation","content_filter_result":{}}}}""";
            String innerOnly = """
                    {"error":{"message":"The response was filtered","code":null,"innererror":{"code":"ResponsibleAIPolicyViolation"}}}""";
            assertThat(tag(classify(failure(message).status(400).rawBody(azure)))).isEqualTo("ContentPolicy");
            assertThat(tag(classify(failure(message).status(400).rawBody(innerOnly)))).isEqualTo("ContentPolicy");
        }

        @Test
        @DisplayName("classifies policy rejections that reuse generic request codes by the provider explanation")
        void classifiesPolicyRejectionsByExplanation() {
            String openai = """
                    {"error":{"message":"Invalid prompt: your prompt was flagged as potentially violating our usage policy. Please try again with a different prompt.","type":"invalid_request_error","param":null,"code":"invalid_prompt"}}""";
            String anthropic = """
                    {"type":"error","error":{"type":"invalid_request_error","message":"Output blocked by content filtering policy"}}""";
            assertThat(List.of(
                            classify(failure("Invalid prompt: your prompt was flagged as potentially violating our usage policy. Please try again with a different prompt.")
                                    .status(400).rawBody(openai)),
                            classify(failure("Output blocked by content filtering policy").status(400).rawBody(anthropic)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("ContentPolicy", "ContentPolicy");
        }

        @Test
        @DisplayName("classifies OpenRouter typed policy errors across its API skins")
        void classifiesOpenRouterTypedPolicyErrors() {
            String chat = """
                    {"id":"gen-abc123","object":"chat.completion.chunk","error":{"code":403,"message":"Your input was flagged","metadata":{"error_type":"content_policy_violation","reasons":["violence"],"flagged_input":"..."}},"choices":[{"index":0,"delta":{"content":""},"finish_reason":"error"}]}""";
            String responses = """
                    {"type":"response.failed","response":{"id":"resp_abc123","status":"failed","error":{"code":"image_content_policy_violation","message":"Your input was flagged"},"error_type":"content_policy_violation"}}""";
            String messages = """
                    {"type":"error","error":{"type":"invalid_request_error","message":"Claude refused to respond","error_type":"refusal"}}""";
            assertThat(List.of(
                            classify(failure("Your input was flagged").status(403).rawBody(chat)),
                            classify(failure("Your input was flagged").rawBody(responses)),
                            classify(failure("Claude refused to respond").rawBody(messages)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("ContentPolicy", "ContentPolicy", "ContentPolicy");
        }

        @Test
        @DisplayName("classifies OpenAI cyber policy refusals before and during a stream")
        void classifiesOpenAiCyberPolicy() {
            String message = "This content was flagged for possible cybersecurity risk. If this seems wrong, try rephrasing your request.";
            String http = "{\"error\":{\"message\":\"" + message + "\",\"type\":\"invalid_request_error\",\"param\":null,\"code\":\"cyber_policy\"}}";
            String frame = "{\"type\":\"error\",\"sequence_number\":1,\"code\":\"cyber_policy\",\"message\":\"" + message + "\",\"param\":null}";
            assertThat(List.of(
                            classify(failure(message).status(400).rawBody(http)),
                            classify(failure("cyber_policy: " + message).rawBody(frame)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("ContentPolicy", "ContentPolicy");
        }

        @Test
        @DisplayName("classifies Alibaba Model Studio data inspection failures")
        void classifiesAlibabaDataInspection() {
            String message = "Green net check failed for text (input): Input data may contain inappropriate content.";
            String alibaba = "{\"request_id\":\"1537ecc9-6873-93f7-9865-6fe4eb1d7851\",\"code\":\"DataInspectionFailed\",\"message\":\"" + message + "\"}";
            expect(tag(classify(failure(message).status(400).rawBody(alibaba)))).toBe("ContentPolicy");
        }

        @Test
        @DisplayName("classifies NewAPI word-filter rejections reported as HTTP 500")
        void classifiesNewApiWordFilter() {
            String message = "Internal server error. Please try again later. (request id: 2026120116251656541766aDkhDqmh)";
            String newapi = "{\"error\":{\"message\":\"" + message + "\",\"type\":\"api_error\",\"param\":\"\",\"code\":\"sensitive_words_detected\"},\"id\":33712,\"org_id\":\"\",\"role\":1}";
            Errors.AIErrorReason failure = classify(failure(message).status(500).rawBody(newapi));
            assertThat(tag(failure)).isEqualTo("ContentPolicy");
            assertThat(new AIError(failure).isRetryable()).isFalse();
        }

        @Test
        @DisplayName("classifies OpenAI image moderation blocks directly and through the Vercel AI Gateway")
        void classifiesOpenAiImageModeration() {
            String message = "Your request was rejected by the safety system. If you believe this is an error, contact us at help.openai.com and include the request ID req_123.";
            String openai = "{\"error\":{\"message\":\"" + message + "\",\"type\":\"image_generation_user_error\",\"param\":null,\"code\":\"moderation_blocked\",\"moderation_details\":{\"moderation_stage\":\"input\",\"categories\":[\"other\"]}}}";
            // The gateway keeps OpenAI's message but replaces its type and drops the code.
            String vercel = "{\"error\":{\"message\":\"" + message + "\",\"type\":\"AI_APICallError\",\"param\":{\"error\":\"" + message + "\",\"statusCode\":400,\"name\":\"AI_APICallError\",\"message\":\"" + message + "\",\"isRetryable\":false}}}";
            assertThat(List.of(
                            classify(failure(message).status(400).rawBody(openai)),
                            classify(failure(message).status(400).rawBody(vercel)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("ContentPolicy", "ContentPolicy");
        }

        @Test
        @DisplayName("recovers policy codes that OpenCode Zen preserves only in its message label")
        void recoversPolicyCodesFromLabel() {
            // Zen drops upstream codes outside its allow-list and replaces the type, but `Protocol.errorMessage`
            // keeps the original code as a `[code]` prefix.
            String zen = "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: [content_filter] The response was filtered\"}}";
            expect(tag(classify(failure("Upstream request failed: [content_filter] The response was filtered")
                    .status(400).rawBody(zen)))).toBe("ContentPolicy");
        }

        @Test
        @DisplayName("classifies Gemini terms-of-use refusals as policy rejections, not authentication failures")
        void classifiesGeminiTermsOfUse() {
            String message = "Request rejected in accordance with our terms of use and policies.";
            String gemini = "{\"error\":{\"code\":403,\"message\":\"" + message + "\",\"status\":\"PERMISSION_DENIED\"}}";
            String zen = "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: [403] " + message + "\"}}";
            assertThat(List.of(
                            classify(failure(message).status(403).rawBody(gemini)),
                            classify(failure("Upstream request failed: [403] " + message).status(403).rawBody(zen)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("ContentPolicy", "ContentPolicy");
        }

        @Test
        @DisplayName("keeps invalid_prompt schema validation failures as invalid requests")
        void keepsInvalidPromptValidationFailures() {
            // Bedrock Mantle reports request validation failures under `invalid_prompt` with a pydantic dump.
            String message = String.join("\n",
                    "SubmitRequestFailure: code=-32602, msg=219 validation errors for ResponsesRequest",
                    "input.list[union[EasyInputMessageParam,ResponseComputerToolCallParam]].2.ResponseComputerToolCallParam.pending_safety_checks",
                    "  Field required [type=missing, input_value={'content': [...], 'role': 'assistant', 'type': 'message'}, input_type=dict]");
            Object failure = classify(failure(message).status(200).rawBody(
                    "{\"response\":{\"status\":\"failed\",\"error\":{\"code\":\"invalid_prompt\",\"message\":\"" + message.replace("\n", "\\n") + "\"}}}"));
            expect(tag(failure)).toBe("InvalidRequest");
        }

        @Test
        @DisplayName("does not infer content policy from policy phrases outside the provider explanation")
        void doesNotInferContentPolicyFromPhrases() {
            Object failure = classify(failure("Provider request failed with HTTP 400").status(400)
                    .rawBody("{\"error\":{\"message\":\"Unknown parameter: content_policy_id\"}}"));
            expect(tag(failure)).toBe("InvalidRequest");
        }

        @Test
        @DisplayName("classifies transient client statuses as provider internal")
        void classifiesTransientClientStatuses() {
            assertThat(List.of(408, 409).stream()
                    .map(status -> tag(classify(failure("HTTP " + status).status(status))))
                    .toList())
                    .containsExactly("ProviderInternal", "ProviderInternal");
        }

        @Test
        @DisplayName("classifies any remaining 4xx status as an invalid request")
        void classifiesRemaining4xxAsInvalidRequest() {
            assertThat(List.of(400, 404, 418, 422, 451).stream()
                    .map(status -> tag(classify(failure("HTTP " + status).status(status))))
                    .toList())
                    .containsExactly("InvalidRequest", "InvalidRequest", "InvalidRequest", "InvalidRequest", "InvalidRequest");
        }

        @Test
        @DisplayName("classifies 402 as exhausted quota")
        void classifies402AsQuota() {
            expect(tag(classify(failure("Payment Required").status(402)))).toBe("QuotaExceeded");
        }

        @Test
        @DisplayName("classifies OpenCode Zen account limits as quota rather than throttling")
        void classifiesZenAccountLimits() {
            var cases = List.of(
                    new String[] {"429", "{\"type\":\"error\",\"error\":{\"type\":\"GoUsageLimitError\",\"message\":\"Go usage limit exceeded\"}}", "Go usage limit exceeded"},
                    new String[] {"429", "{\"type\":\"error\",\"error\":{\"type\":\"BudgetLimitError\",\"message\":\"A budget policy for this model has been reached.\"}}", "A budget policy for this model has been reached."},
                    // Google clients get Google's envelope, naming the refusal in its ErrorInfo.
                    new String[] {"429", """
                            {"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"A budget policy for this model has been reached.","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"BudgetLimitError","domain":"opencode.ai","metadata":{"coverage":"models","resetsAt":"2026-11-01T00:00:00.000Z"}}]}}""", "A budget policy for this model has been reached."},
                    new String[] {"429", "{\"type\":\"error\",\"error\":{\"type\":\"FreeUsageLimitError\",\"message\":\"Rate limit exceeded. Please try again later.\"}}", "Rate limit exceeded. Please try again later."},
                    new String[] {"402", "{\"type\":\"error\",\"error\":{\"type\":\"CreditLimitExceeded\",\"message\":\"Credit limit exceeded.\"}}", "Credit limit exceeded."},
                    new String[] {"402", "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Insufficient account funds\"}}", "Upstream request failed: Insufficient account funds"},
                    new String[] {"402", "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Account invoice is overdue\"}}", "Upstream request failed: Account invoice is overdue"},
                    new String[] {"429", "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Account budget exceeded\"}}", "Upstream request failed: Account budget exceeded"});
            assertThat(cases.stream()
                    .map(c -> tag(classify(failure(c[2]).status(Integer.parseInt(c[0])).rawBody(c[1]))))
                    .toList())
                    .isEqualTo(cases.stream().map(c -> "QuotaExceeded").toList());
        }

        @Test
        @DisplayName("classifies Z.ai plan and balance limits as quota rather than throttling")
        void classifiesZaiPlanLimits() {
            var cases = List.of(
                    new String[] {"1113", "Insufficient balance or no resource package. Please recharge."},
                    new String[] {"1308", "Usage limit reached for 5 hours. Your limit will reset at 2026-10-01 00:00:00"},
                    new String[] {"1309", "Your GLM Coding Plan package has expired and is temporarily unavailable. You can resume using it after renewing the subscription on the official website."},
                    new String[] {"1310", "Weekly/Monthly Limit Exhausted. Your limit will reset at 2026-10-01 00:00:00"},
                    new String[] {"1311", "Your current subscription plan does not yet include access to glm-5"},
                    new String[] {"1314", "Your enterprise package has expired. Please contact your enterprise administrator."});
            var tags = cases.stream()
                    .map(c -> tag(classify(failure(c[1]).status(429).rawBody("{\"error\":{\"code\":\"" + c[0] + "\",\"message\":\"" + c[1] + "\"}}"))))
                    .toList();
            // Z.ai's Anthropic-compatible endpoint wraps the code and request ID into the message.
            String wrapped = "[1309][Your GLM Coding Plan package has expired and is temporarily unavailable. You can resume using it after renewing the subscription on the official website.][20260929132151e73af01340d54b58]";
            var all = new java.util.ArrayList<>(tags);
            all.add(tag(classify(failure(wrapped).status(429).rawBody(
                    "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"code\":\"1309\",\"message\":\"" + wrapped + "\"}}"))));
            assertThat(all).isEqualTo(all.stream().map(t -> "QuotaExceeded").toList());
        }

        @Test
        @DisplayName("classifies Z.ai prompt length rejections as context overflow")
        void classifiesZaiPromptLength() {
            var cases = List.of(
                    new String[] {"Prompt 超长", "{\"error\":{\"code\":\"1261\",\"message\":\"Prompt 超长\"}}"},
                    new String[] {"Prompt too long", "{\"error\":{\"code\":\"1261\",\"message\":\"Prompt too long\"}}"},
                    new String[] {"[1261][Prompt too long][2026092913]", "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"code\":\"1261\",\"message\":\"[1261][Prompt too long][2026092913]\"}}"});
            assertThat(cases.stream()
                    .map(c -> classificationOrTag(classify(failure(c[0]).status(400).rawBody(c[1]))))
                    .toList())
                    .containsExactly("context-overflow", "context-overflow", "context-overflow");
        }

        @Test
        @DisplayName("classifies Z.ai sensitive content rejections as content policy")
        void classifiesZaiSensitiveContent() {
            String message = "System detected potentially unsafe or sensitive content in input or generation. Please avoid using prompts that may generate sensitive content. Thank you for your cooperation.";
            expect(tag(classify(failure(message).status(400)
                    .rawBody("{\"error\":{\"code\":\"1301\",\"message\":\"" + message + "\"}}")))).toBe("ContentPolicy");
        }

        @Test
        @DisplayName("keeps Z.ai throttling and overload retryable")
        void keepsZaiThrottlingRetryable() {
            assertThat(List.of(
                            classify(failure("Rate limit reached for requests").status(429)
                                    .rawBody("{\"error\":{\"code\":\"1302\",\"message\":\"Rate limit reached for requests\"}}")),
                            classify(failure("The service may be temporarily overloaded, please try again later").status(429)
                                    .rawBody("{\"error\":{\"code\":\"1305\",\"message\":\"The service may be temporarily overloaded, please try again later\"}}")))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("RateLimit", "RateLimit");
        }

        @Test
        @DisplayName("classifies Bedrock throttling as a retryable rate limit, not context overflow")
        void classifiesBedrockThrottling() {
            // Bedrock throttles with 429 ThrottlingException and a "Too many tokens" message; the token phrasing used to
            // classify it as overflow and compact the session instead of retrying.
            var bodies = List.of(
                    "{\"message\":\"Too many tokens, please wait before trying again.\"}",
                    "{\"message\":\"Too many tokens per day, please wait before trying again.\"}");
            for (String body : bodies) {
                var error = new AIError(classify(failure(ProviderError.providerErrorMessage(body)).status(429).rawBody(body)));
                assertThat(error.reason()).isInstanceOf(Tagged.class);
                assertThat(tag(error.reason())).isEqualTo("RateLimit");
                assertThat(error.details().kind()).isNotEqualTo("context-overflow");
                assertThat(error.isRetryable()).isTrue();
            }
            expect(ProviderError.isContextOverflowMessage("Too many tokens, please wait before trying again.")).toBe(false);
            expect(ProviderError.isContextOverflowMessage("Too many tokens per day, please wait before trying again.")).toBe(false);
            // Plain overflow phrasing without the throttle cue still compacts.
            expect(ProviderError.isContextOverflowMessage("Too many tokens")).toBe(true);
        }

        @Test
        @DisplayName("classifies 429 throttles as retryable rate limits, not context overflow")
        void classifies429Throttles() {
            var bodies = List.of(
                    // Cerebras, captured live
                    "{\"message\":\"Tokens per minute limit exceeded - too many tokens processed.\",\"type\":\"too_many_tokens_error\",\"param\":\"quota\",\"code\":\"token_quota_exceeded\"}",
                    "{\"message\":\"Token limit reached: too many tokens per minute for this model.\"}",
                    "{\"error\":{\"message\":\"User 10s request rate limit exhausted (3 of 3).\",\"type\":\"rate_limit_exceeded\",\"code\":null}}");
            for (String body : bodies) {
                var error = new AIError(classify(failure(ProviderError.providerErrorMessage(body))
                        .status(429).rawBody(body).retryAfterMs(4000L)));
                assertThat(tag(error.reason())).isEqualTo("RateLimit");
                assertThat(error.reason()).isInstanceOf(Errors.RateLimitError.class);
                assertThat(((Errors.RateLimitError) error.reason()).retryAfterMs()).isEqualTo(4000L);
                assertThat(error.isRetryable()).isTrue();
            }
        }

        @Test
        @DisplayName("does not infer context overflow from known throttling exceptions")
        void doesNotInferContextOverflowFromThrottling() {
            var cases = List.of(
                    failure("").status(429).data(Map.of("code", "ThrottlingException")),
                    failure("").status(429).rawBody("{\"__type\":\"com.amazonaws.bedrock#ThrottlingException\"}"),
                    failure("").rawBody("{\"exception\":{\"type\":\"throttlingException\"}}"),
                    failure("").status(429).http(http("https://bedrock.test/model/example/converse-stream", 429,
                            Map.of("x-amzn-errortype", "ThrottlingException:http://internal.amazon.com/coral/"))));
            for (ProviderFailure input : cases) {
                for (String message : List.of("Token limit exceeded", "Too many tokens, please try again later")) {
                    var error = new AIError(classify(new ProviderFailure(message)
                            .status(input.status()).data(input.data()).rawBody(input.rawBody()).http(input.http())));
                    assertThat(tag(error.reason())).isEqualTo("RateLimit");
                    assertThat(error.details().kind()).isNotEqualTo("context-overflow");
                    assertThat(error.isRetryable()).isTrue();
                }
            }
            assertInvalid(classify(failure("prompt is too long").status(400).data(Map.of("code", "ValidationException"))),
                    "context-overflow");
        }

        @Test
        @DisplayName("does not let substituted server codes make a 4xx retryable")
        void doesNotLetSubstitutedServerCodesMakeA4xxRetryable() {
            String openai = "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Model is unavailable.\"}}";
            String anthropic = "{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"Upstream request failed: Model is unavailable.\"}}";
            String message = "Upstream request failed: Model is unavailable.";
            assertThat(List.of(
                            classify(failure(message).status(400).rawBody(openai)),
                            classify(failure(message).status(400).rawBody(anthropic)))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("InvalidRequest", "InvalidRequest");
            // Without a contradicting status the same codes still mark provider trouble.
            expect(tag(classify(failure(message).rawBody(openai)))).toBe("ProviderInternal");
            expect(tag(classify(failure(message).status(200).rawBody(openai)))).toBe("ProviderInternal");
        }

        @Test
        @DisplayName("classifies nested provider codes when a top-level code is also present")
        void classifiesNestedProviderCodes() {
            assertThat(List.of(
                            classify(failure("{\"code\":\"bad_request\",\"error\":{\"code\":\"usage_not_included\"}}")),
                            classify(failure("{\"code\":\"bad_request\",\"error\":{\"code\":\"server_error\"}}")),
                            classify(failure("{\"code\":\"bad_request\",\"error\":{\"type\":\"invalid_request_error\"}}")))
                    .stream().map(ProviderErrorTest::tag).toList())
                    .containsExactly("QuotaExceeded", "ProviderInternal", "InvalidRequest");
        }

        @Test
        @DisplayName("leaves unrecognized failures unclassified for the retry default")
        void leavesUnrecognizedFailuresUnclassified() {
            expect(tag(classify(failure("{\"error\":{\"message\":\"no_kv_space\"}}")))).toBe("UnknownProvider");
            expect(tag(classify(failure("{\"type\":\"error\",\"error\":{\"code\":123}}")))).toBe("UnknownProvider");
            expect(tag(classify(failure("not-json")))).toBe("UnknownProvider");
            expect(tag(classify(failure("network error")))).toBe("UnknownProvider");
        }
    }

    @Nested
    @DisplayName("provider error rawBody classification")
    class RawBodyClassification {

        @Test
        @DisplayName("classifies provider envelopes without separate code inputs")
        void classifiesProviderEnvelopes() {
            var cases = List.of(
                    new String[] {"{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Try again\"}}", "ProviderInternal"},
                    new String[] {"{\"error\":{\"code\":\"insufficient_quota\",\"message\":\"Request failed\"}}", "QuotaExceeded"},
                    new String[] {"{\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"authentication_error\",\"message\":\"Denied\"}}}", "Authentication"},
                    new String[] {"{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"message\":\"Try again\"}}", "ProviderInternal"},
                    new String[] {"{\"exception\":{\"type\":\"throttlingException\",\"details\":{\"message\":\"Try again\"}}}", "RateLimit"});
            for (String[] c : cases) {
                Object reason = classify(failure("Request failed").rawBody(c[0]));
                assertThat(tag(reason)).isEqualTo(c[1]);
                assertThat(bodyOf(reason)).isEqualTo(c[0]);
            }
        }

        @Test
        @DisplayName("classifies separately supplied SDK data without replacing the response body")
        void classifiesSeparatelySuppliedData() {
            Object[] values = {Map.of("error", Map.of("code", "authentication_error")),
                    "{\"error\":{\"code\":\"authentication_error\"}}"};
            for (Object value : values) {
                Object reason = classify(failure("Request failed").status(400)
                        .rawBody("{\"message\":\"Request failed\"}").data(value));
                assertThat(tag(reason)).isEqualTo("Authentication");
                assertThat(bodyOf(reason)).isEqualTo("{\"message\":\"Request failed\"}");
            }
        }

        @Test
        @DisplayName("classifies Workers AI context window rejections as context overflow despite HTTP 413")
        void classifiesWorkersAi() {
            String message = "AiError: Ai: The estimated number of input and maximum output tokens (900047) exceeded this model context window limit (32000). (17851589-f2e6-405d-b67c-5550e52ee1c1)";
            Object reason = classify(failure(message).status(413).rawBody(
                    "{\"errors\":[{\"message\":\"" + message + "\",\"code\":5021}],\"success\":false,\"result\":{},\"messages\":[]}"));
            assertThat(classificationOrTag(reason)).isEqualTo("context-overflow");
        }

        @Test
        @DisplayName("classifies Amazon Nova input token rejections as context overflow")
        void classifiesAmazonNova() {
            String message = "The model returned the following errors: Input Tokens Exceeded: Number of input tokens exceeds maximum length. Please update the input to try again.";
            Object reason = classify(failure(message).rawBody(
                    "{\"headers\":{\":exception-type\":{\"type\":\"string\",\"value\":\"validationException\"},\":content-type\":{\"type\":\"string\",\"value\":\"application/json\"},\":message-type\":{\"type\":\"string\",\"value\":\"exception\"}},\"body\":\"{\\\"message\\\":\\\"" + message + "\\\"}\"}"));
            assertThat(classificationOrTag(reason)).isEqualTo("context-overflow");
        }

        @Test
        @DisplayName("separates Cohere prompt overflow from output limit rejections")
        void separatesCohere() {
            java.util.function.Function<String, String> classify = message -> classificationOrTag(
                    classify(failure(message).status(400).rawBody("{\"error_type\":\"TOO_MANY_TOKENS\",\"message\":\"" + message + "\"}")));
            assertThat(classify.apply(
                    "too many tokens: size limit exceeded by 168512 tokens. Try using shorter or fewer inputs. The limit for this model is 132000 tokens."))
                    .isEqualTo("context-overflow");
            assertThat(classify.apply(
                    "too many tokens: max tokens must be less than or equal to 4096, the maximum output length for this model - received 1000000."))
                    .isNull();
        }

        @Test
        @DisplayName("classifies invalid API keys reported as HTTP 400 as authentication failures")
        void classifiesInvalidApiKeys() {
            String rawBody = """
                    {"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"},{"@type":"type.googleapis.com/google.rpc.LocalizedMessage","locale":"en-US","message":"API key not valid. Please pass a valid API key."}]}}""";
            expect(tag(classify(failure("API key not valid. Please pass a valid API key.").status(400).rawBody(rawBody))))
                    .toBe("Authentication");
            // xAI
            expect(tag(classify(failure("Incorrect API key provided. You can obtain an API key from https://console.x.ai.")
                    .status(400).rawBody("{\"code\":\"invalid-argument\",\"error\":\"Incorrect API key provided.\"}"))))
                    .toBe("Authentication");
        }

        @Test
        @DisplayName("classifies overflow signals buried in the raw payload when the summary is vague")
        void classifiesOverflowInRawPayload() {
            Object reason = classify(failure("Request failed").rawBody(
                    "{\"error\":{\"message\":\"This model's maximum context length is 40960 tokens\"}}"));
            assertInvalid(reason, "context-overflow");
        }

        @Test
        @DisplayName("extracts nested codes from the raw payload")
        void extractsNestedCodes() {
            expect(tag(classify(failure("Request failed").rawBody("{\"error\":{\"code\":\"insufficient_quota\"}}"))))
                    .toBe("QuotaExceeded");
            // Z.ai Responses stream rejections
            expect(tag(classify(failure("Unknown Model, please check the model code.").rawBody(
                    "{\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"model_not_found\"}}}"))))
                    .toBe("InvalidRequest");
            expect(tag(classify(failure("Your GLM Coding Plan package has expired and is temporarily unavailable.").rawBody(
                    "{\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"permission_denied\"}}}"))))
                    .toBe("Authentication");
        }
    }

    @Nested
    @DisplayName("provider error messages")
    class Messages {

        @Test
        @DisplayName("reads messages from common error body layouts")
        void readsMessagesFromCommonLayouts() {
            assertThat(List.of(
                            "{\"error\":{\"message\":\"Invalid API Key\",\"type\":\"invalid_request_error\"}}",
                            "{\"code\":\"invalid-argument\",\"error\":\"Incorrect API key provided.\"}",
                            "{\"message\":\"1 validation error detected\"}",
                            "{\"Message\":\"Invalid API Key format: Must start with pre-defined prefix\"}",
                            "{\"type\":\"about:blank\",\"title\":\"Gone\",\"status\":410,\"detail\":\"The model has reached its end of life\"}",
                            "{\"result\":null,\"success\":false,\"errors\":[{\"code\":10000,\"message\":\"Authentication error\"}]}")
                    .stream().map(ProviderError::providerErrorMessage).toList())
                    .containsExactly(
                            "Invalid API Key",
                            "Incorrect API key provided.",
                            "1 validation error detected",
                            "Invalid API Key format: Must start with pre-defined prefix",
                            "The model has reached its end of life",
                            "Authentication error");
        }

        @Test
        @DisplayName("prefers the nested error message over a top-level message")
        void prefersNestedErrorMessage() {
            expect(ProviderError.providerErrorMessage("{\"message\":\"Bad Request\",\"error\":{\"message\":\"model not found\"}}"))
                    .toBe("model not found");
        }

        @Test
        @DisplayName("ignores blank, non-string, and non-JSON messages")
        void ignoresBlankNonStringAndNonJson() {
            assertThat(List.of(
                            "{\"error\":{\"message\":\"  \"}}",
                            "{\"message\":{\"detail\":[{\"msg\":\"too high\"}]}}",
                            "{\"errors\":[]}",
                            "invalid parameter").stream()
                    .map(ProviderError::providerErrorMessage)
                    .toList())
                    .containsExactly(null, null, null, null);
        }
    }

    @Nested
    @DisplayName("AIError details")
    class Details {

        final AIError rateLimit = new AIError(new Errors.RateLimitError("Rate limit reached", null,
                http("https://api.test/v1", 429, Map.of("retry-after", "2")), null, 2000L, null));
        final String invalidBody = "{\"error\":{\"message\":\"model not found\",\"type\":\"invalid_request_error\",\"code\":\"model_not_found\"}}";
        final AIError invalidRequest = new AIError(classify(failure(ProviderError.providerErrorMessage(invalidBody))
                .status(404).rawBody(invalidBody).http(http("https://api.test/v1", 404, Map.of()))));
        final AIError transport = new AIError(transport("socket hang up", "http", "request", null));

        @Test
        @DisplayName("reads each kind's fields from the reason")
        void readsEachKindsFields() {
            assertThat(rateLimit.details()).isInstanceOf(Errors.AIErrorDetails.RateLimit.class);
            var rl = (Errors.AIErrorDetails.RateLimit) rateLimit.details();
            assertThat(rl.kind()).isEqualTo("rate-limit");
            assertThat(rl.status()).isEqualTo(429L);
            assertThat(rl.retryAfterMs()).isEqualTo(2000L);
            assertThat(invalidRequest.details()).isInstanceOf(Errors.AIErrorDetails.InvalidRequest.class);
            var ir = (Errors.AIErrorDetails.InvalidRequest) invalidRequest.details();
            assertThat(ir.kind()).isEqualTo("invalid-request");
            assertThat(ir.status()).isEqualTo(404L);
            assertThat(ir.code()).isEqualTo("model_not_found");
            assertThat(transport.details()).isInstanceOf(Errors.AIErrorDetails.Network.class);
            assertThat(((Errors.AIErrorDetails.Network) transport.details()).kind()).isEqualTo("network");
            var reset = new AIError(new Errors.TransportError("reset", null, null, null, "http", "read", "ECONNRESET",
                    null, null, null, null, null));
            assertThat(((Errors.AIErrorDetails.Network) reset.details()).code()).isEqualTo("ECONNRESET");
        }

        final String message = "failed";
        // One of each reason, and of each value of the fields a kind is read from.
        final List<AIError> everyReason = List.of(
                new Errors.InvalidRequestError(message, null, null, null, null, "context-overflow"),
                new Errors.InvalidRequestError(message, null, null, null, null, "payload-too-large"),
                new Errors.InvalidRequestError(message, null, null, null, null, "media-limit"),
                new Errors.InvalidRequestError(message, null, null, null, null, "invalid-reasoning"),
                new Errors.InvalidRequestError(message, null, null, null, null, null),
                new Errors.UnsupportedOperationError(message, null, null, null, "compact", null, null),
                new Errors.AuthenticationError(message, null, null, null),
                new Errors.RateLimitError(message, null, null, null, null, null),
                new Errors.QuotaExceededError(message, null, null, null, null),
                new Errors.ContentPolicyError(message, null, null, null),
                new Errors.ProviderInternalError(message, null, null, null, null),
                new Errors.TransportError(message, null, null, null, "http", "request", "Timeout", null, null, null, null, null),
                new Errors.TransportError(message, null, null, null, "websocket", "read", null, null, null, null, null, null),
                new Errors.InvalidProviderOutputError(message, null, null, null, null, null),
                new Errors.InvalidProviderOutputError(message, null, null, null, "incomplete-stream", null),
                new Errors.UnknownProviderError(message, null, null, null),
                new Errors.TimeoutError(message, null, null, null, 1000L)).stream()
                .map(AIError::new)
                .toList();

        @Test
        @DisplayName("names every reason's kind")
        void namesEveryReasonsKind() {
            assertThat(everyReason.stream().map(error -> error.details().kind()).toList())
                    .containsExactly(
                            "context-overflow",
                            "payload-too-large",
                            "media-limit",
                            "invalid-reasoning",
                            "invalid-request",
                            "unsupported",
                            "auth",
                            "rate-limit",
                            "quota-exceeded",
                            "content-filter",
                            "provider",
                            "timeout",
                            "network",
                            "invalid-output",
                            "provider",
                            "provider",
                            "timeout");
        }

        @Test
        @DisplayName("provider kinds split by retryability, timeouts name their scope, and the guards read any value")
        void providerKindsSplitByRetryability() {
            var cases = List.<Object[]>of(
                    new Object[] {new Errors.ProviderInternalError(message, null, null, null, null), "provider", true},
                    new Object[] {new Errors.UnknownProviderError(message, null, null, null), "provider", true},
                    new Object[] {new Errors.InvalidProviderOutputError(message, null, null, null, "incomplete-stream", null), "provider", true},
                    new Object[] {new Errors.InvalidProviderOutputError(message, null, null, null, null, "openai-chat"), "invalid-output", false},
                    new Object[] {transportTimeout("headers"), "timeout", true},
                    new Object[] {transportTimeout("chunk"), "timeout", true},
                    new Object[] {transportTimeout("total"), "timeout", true},
                    new Object[] {transportTimeout(null), "timeout", true},
                    new Object[] {new Errors.TimeoutError(message, null, null, null, 1000L), "timeout", false});
            for (Object[] c : cases) {
                AIError error = new AIError((Errors.AIErrorReason) c[0]);
                assertThat(error.details().kind()).isEqualTo(c[1]);
                assertThat(error.isRetryable()).isEqualTo(c[2]);
                assertThat(Errors.isRetryable(error)).isEqualTo(c[2]);
            }
            AIError overflow = new AIError(new Errors.InvalidRequestError(message, null, null, null, null, "context-overflow"));
            assertThat(overflow.isContextOverflow()).isTrue();
            assertThat(Errors.isContextOverflow(overflow)).isTrue();
            assertThat(everyReason.stream().filter(Errors::isContextOverflow).toList()).containsExactly(everyReason.get(0));
            assertThat(Errors.isRetryable(new RuntimeException("retry"))).isFalse();
            assertThat(Errors.isContextOverflow("context-overflow")).isFalse();
        }

        Errors.TransportError transportTimeout(String timeout) {
            return new Errors.TransportError(message, null, null, null, "http", "read", "Timeout", null, null, null, null, timeout);
        }

        @Test
        @DisplayName("context-overflow, payload-too-large, media-limit and invalid-reasoning are exactly the classified invalid requests")
        void classifiedInvalidRequestsAreExact() {
            for (AIError error : everyReason) {
                for (String classification : List.of("context-overflow", "payload-too-large", "media-limit", "invalid-reasoning")) {
                    boolean classified = error.reason() instanceof Errors.InvalidRequestError r
                            && classification.equals(r.classification());
                    assertThat(error.details().kind().equals(classification)).isEqualTo(classified);
                }
            }
        }

        @Test
        @DisplayName("details carry the same status, code and retry delay as the getters")
        void detailsCarryGetterValues() {
            for (AIError error : everyReason) {
                if (error.details() instanceof Errors.AIErrorDetails.RateLimit d) {
                    assertThat(d.status()).isEqualTo(error.status());
                    assertThat(d.retryAfterMs()).isEqualTo(error.retryAfterMs());
                }
                if (error.details() instanceof Errors.AIErrorDetails.Provider d) {
                    assertThat(d.status()).isEqualTo(error.status());
                    assertThat(d.retryAfterMs()).isEqualTo(error.retryAfterMs());
                }
            }
        }

        @Test
        @DisplayName("status")
        void status() {
            assertThat(java.util.Arrays.asList(rateLimit.status(), invalidRequest.status(), transport.status()))
                    .containsExactly(429L, 404L, null);
        }

        @Test
        @DisplayName("code")
        void code() {
            assertThat(java.util.Arrays.asList(rateLimit.code(), invalidRequest.code(), transport.code()))
                    .containsExactly(null, "model_not_found", null);
            assertThat(new AIError(new Errors.TransportError("reset", null, null, null, "http", "read", "ECONNRESET", null, null, null, null, null))
                    .code()).isEqualTo("ECONNRESET");
        }

        @Test
        @DisplayName("isRetryable")
        void isRetryable() {
            assertThat(tag(invalidRequest.reason())).isEqualTo("InvalidRequest");
            assertThat(List.of(rateLimit.isRetryable(), invalidRequest.isRetryable(), transport.isRetryable()))
                    .containsExactly(true, false, true);
        }

        @Test
        @DisplayName("retryHint applies to failed responses, not streams that drop after a successful one")
        void retryHintAppliesToFailedResponses() {
            var failures = new java.util.function.BiFunction<Integer, String, AIError>() {
                @Override
                public AIError apply(Integer status, String hint) {
                    return new AIError(new Errors.TransportError(
                            "Connection lost while reading the response: ECONNRESET", null,
                            http("https://api.test/v1", status, Map.of("x-should-retry", hint)), null,
                            "http", "read", "ECONNRESET", null, null, null, null, null));
                }
            };
            assertThat(List.of(failures.apply(500, "false").retryHint(), failures.apply(500, "true").retryHint()))
                    .containsExactly(false, true);
            assertThat(java.util.Arrays.asList(failures.apply(200, "false").retryHint(), failures.apply(200, "true").retryHint()))
                    .containsExactly(null, null);
            assertThat(failures.apply(500, "false").isRetryable()).isFalse();
            assertThat(failures.apply(200, "false").isRetryable()).isTrue();
        }

        @Test
        @DisplayName("retryAfterMs")
        void retryAfterMs() {
            assertThat(java.util.Arrays.asList(rateLimit.retryAfterMs(), invalidRequest.retryAfterMs(), transport.retryAfterMs()))
                    .containsExactly(2000L, null, null);
        }
    }
}
