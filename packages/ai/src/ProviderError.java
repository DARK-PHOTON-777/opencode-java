package opencode.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.schema.Errors;
import opencode.ai.utils.ProviderCodes;

/**
 * Port of provider-error.ts (classification of provider failures into typed {@link Errors} reasons).
 *
 * <p>Classification records affirmative evidence about a failure. Deterministic failures need positive identification
 * (a 4xx status, quota, auth or policy signals); anything unrecognized stays {@code UnknownProvider}, which the session
 * retry policy treats as retry-eligible.
 */
public final class ProviderError {
    private ProviderError() {}

    private static final int I = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static Pattern re(String regex) {
        return Pattern.compile(regex, I);
    }

    private static final List<Pattern> PATTERNS = List.of(
            re("prompt is too long"),
            re("input is too long for (?:the )?(?:requested|selected) model"),
            // OpenCode Go
            re("too large for the model'?s configured input limit"),
            // Tencent TokenHub code 400003, which OpenCode Go passes through for Hy models.
            re("input tokens exceeds? the model'?s? context limit"),
            // Cloudflare Workers AI reports this as HTTP 413.
            re("exceeded this model context window limit"),
            re("exceeds the context window"),
            re("exceeds (?:the )?(?:model'?s )?maximum context length(?: of [\\d,]+ tokens?|\\s*\\([\\d,]+\\))"),
            re("input token count.*exceeds the maximum"),
            // Amazon Nova on Bedrock reports this as a mid-stream validationException.
            re("number of input tokens exceeds maximum length"),
            re("tokens in request more than max tokens allowed"),
            re("maximum prompt length is \\d+"),
            re("reduce the length of the messages"),
            // DeepInfra
            re("requested input length \\d+ exceeds maximum input length"),
            re("maximum context length is \\d+ tokens"),
            re("exceeds (?:the )?maximum allowed input length of [\\d,]+ tokens?"),
            // Novita omits the token counts.
            re("input(?: \\(\\d+ tokens\\))? is longer than the model'?s context length"),
            re("exceeds the limit of \\d+"),
            re("exceeds the available context size"),
            re("greater than the context length"),
            // Hugging Face Text Generation Inference, e.g. Together
            re("`inputs` tokens \\+ `max_new_tokens` must be <= \\d+"),
            re("context window exceeds limit"),
            // LiteLLM's ContextWindowExceededError
            re("context window exceeded"),
            re("exceeded model token limit"),
            re("context[_ ]length[_ ]exceeded"),
            re("context length is only \\d+ tokens"),
            re("input length.*exceeds.*context length"),
            // Z.ai code 1261 arrives as `Prompt too long`, `Prompt exceeds max length` or `Prompt 超长`.
            re("prompt (?:too long|exceeds max length|超长)"),
            re("too large for model with \\d+ maximum context length"),
            re("prompt has [\\d,]+ tokens?, but the configured context size is [\\d,]+ tokens?"),
            re("model_context_window_exceeded"),
            re("range of input length should be"),
            re("too many tokens"),
            re("token limit exceeded"));

    private static final List<Pattern> PAYLOAD_PATTERNS = List.of(
            re("request entity too large"),
            re("payload too large"),
            re("request too large"),
            re("\\bdecoded body exceeds \\d+ bytes\\b"),
            re("\\brequest bodies must be at most \\d+(?:\\.\\d+)?\\s*(?:b|bytes|kb|kib|mb|mib|gb|gib)\\b"),
            re("\\bmessage size \\(\\d+ bytes\\) exceeds [\\d.]+\\s*mb limit\\b"),
            re("\\brequest body(?: is)? too large\\b"),
            re("\\brequest size exceeds the limit of\\b"),
            re("\\bexceeds the body size limit\\b"),
            re("\\brequest exceeds the maximum (?:size|number of bytes)\\b"),
            // GitHub Copilot answers a body it can't read in time with HTTP 408 user_request_timeout and this hint.
            re("\\buse a smaller request size\\b"));

    private static final Set<String> MEDIA_LIMIT_CODES =
            Set.of("too_many_images", "too_many_videos", "too_many_pdfs", "too_many_audios");

    private static final List<Pattern> MEDIA_LIMIT_PATTERNS = List.of(
            re("\\btoo many (?:images?|pdfs?|videos?|audios?|media files?)\\b(?!\\s*(?:pages?|tokens?|pixels?|px|bytes?))"),
            re("\\btoo much media\\b"),
            re("\\b(?:image|pdf|video|audio) count exceeds (?:the )?(?:max(?:imum)?|limit)\\b"),
            re("\\brequest contains \\d+ (?:images?|pdfs?|videos?|audios?),?\\s*exceeding (?:the )?(?:max(?:imum)?|limit)\\b"),
            re("\\b(?:total )?number of (?:the )?(?:input )?(?:images?|pdfs?|videos?|audios?)\\b(?!\\s*(?:pages?|tokens?|pixels?|px|bytes?)).{0,20}\\bexceeds?\\b.{0,25}\\b(?:max(?:imum)?|limit)\\b"),
            re("\\bexceed(?:s|ed|ing) (?:the )?max(?:imum)? (?:allowed )?(?:number|count) of (?:images?|pdfs?|videos?|audios?)\\b(?!\\s*(?:pages?|tokens?|pixels?|px|bytes?))"),
            re("\\bat most \\d+ (?:new )?(?:image|pdf|video|audio)(?:s|\\(s\\))?\\b(?!\\s*(?:pixels?|px|mb|mib|kb|kib|gb|gib|bytes?|pages?|tokens?))"),
            re("\\b(?:images?|pdfs?|videos?|audios?) exceed(?:s|ed)? the api limit\\b"),
            re("\\ba request may include (?:one|\\d+) (?:images?|pdfs?|videos?|audios?)\\b"));

    private static final List<Pattern> EXCLUSIONS = List.of(
            re("^(throttling error|service unavailable):"),
            re("rate limit"),
            re("too many requests"),
            // Request-body byte caps such as Z.ai's and Console's 64 MiB 413 are payload-too-large, not token overflow.
            re("\\brequest size exceeds the limit of\\b"),
            re("\\brequest bodies must be at most\\b"),
            // Cohere reports an output limit above the model maximum as "too many tokens"; compaction cannot fix it.
            re("max[_ ]tokens must be less than"),
            // Bedrock phrases throttling as "Too many tokens[, per day], please wait..."; it is a 429 to retry, not overflow.
            re("too many tokens(?: per day)?, please wait"));

    // OpenCode Zen reports account caps as typed 429/402 errors that are not throttles.
    private static final Set<String> QUOTA_CODES = Set.of(
            "insufficient_quota",
            "usage_not_included",
            "billing_error",
            "gousagelimiterror",
            "budgetlimiterror",
            "freeusagelimiterror",
            "creditlimitexceeded");
    // Google reports an invalid API key as HTTP 400 INVALID_ARGUMENT with this `details[].reason`.
    // Z.ai's Responses API reports account and plan rejections mid-stream as `permission_denied`.
    private static final Set<String> AUTH_CODES =
            Set.of("authentication_error", "permission_error", "permission_denied", "api_key_invalid");
    private static final Set<String> SERVER_CODES = Set.of(
            "api_error",
            "internal_error",
            "internalserverexception",
            "modelstreamerrorexception",
            "overloaded_error",
            "server_error",
            "server_is_overloaded",
            "slow_down",
            "serviceunavailableexception");
    // `invalid_request` is the Vercel AI Gateway's code for an upstream request rejection.
    private static final Set<String> INVALID_REQUEST_CODES = Set.of(
            "model_not_found",
            "invalid_prompt",
            "invalid_request",
            "invalid_request_error",
            "validationexception");
    // Azure OpenAI reports `content_filter` with `innererror.code` ResponsibleAIPolicyViolation.
    // OpenRouter tags provider failures with a typed `error_type`; its Responses skin also emits
    // `image_content_policy_violation` as the native code. Alibaba Model Studio reports moderation rejections as
    // `DataInspectionFailed`. OpenAI Images reports `moderation_blocked`.
    private static final Set<String> CONTENT_POLICY_CODES = Set.of(
            "content_filter",
            "content_moderation",
            "responsibleaipolicyviolation",
            "content_policy_violation",
            "image_content_policy_violation",
            // OpenAI's cybersecurity safeguard, as an HTTP 400 or a mid-stream error frame.
            "cyber_policy",
            "refusal",
            "datainspectionfailed",
            "moderation_blocked",
            // Gemini Decisions rejects blocked input with these `error.code` strings on a 400.
            "safety",
            "prohibited_content",
            "blocklist",
            "image_safety",
            "content_blocked",
            // NewAPI-based proxies report their word filter as HTTP 500 with this `error.code`.
            "sensitive_words_detected");
    // OpenCode Zen replaces upstream codes outside its allow-list but keeps the original as a `[code]` label at the
    // start of the rewritten message.
    private static final Pattern GATEWAY_CODE_LABEL = Pattern.compile("^[^:\\n]+: \\[([A-Za-z0-9_.-]+)\\]");
    // xAI reports an invalid API key as HTTP 400 with the generic `invalid-argument` code.
    private static final Pattern AUTH_TEXT = re("incorrect api key provided");
    private static final Pattern RATE_LIMIT_TEXT = re("rate increased too quickly|rate[-_\\s]?limit|too[_\\s]?many[_\\s]?requests");
    // Only consulted on 429, where throttles and account caps share a status. Z.ai reports balance, plan expiry, plan
    // limits, and plan model access on 429. Cerebras reports its per-minute token throttle as `token_quota_exceeded`;
    // that is a rate limit.
    private static final Pattern QUOTA_TEXT = re(
            "insufficient[-_\\s]?(?:quota|balance)|(?<!token_)quota[-_\\s]?exceeded|budget exceeded|usage limit|(?<!rate[-_\\s]?)limit exhausted|package has expired|plan does not yet include");
    // Policy rejections without a dedicated code, matched against the provider's own explanation only.
    private static final Pattern CONTENT_POLICY_TEXT = re(
            "violating our usage policy|blocked by content filtering policy|content[-_\\s]?policy|rejected (?:as a result of our|by the) safety system|detected potentially unsafe or sensitive content|rejected in accordance with our terms of use");
    // Anthropic: "messages.1.content.0: Invalid `signature` in `thinking` block".
    private static final Pattern THINKING_SIGNATURE_TEXT = re("invalid \\W?signature\\W? in \\W?thinking\\W? block");
    private static final Pattern SERVER_ERROR_TEXT = re(
            "\\b(?:try again|(?:please |you can )?retry (?:the |this |your )?request|try (?:the |this |your )?request again|(?:currently |temporarily )?at capacity|overloaded|temporarily unavailable|service[-_\\s]?unavailable|(?:server|internal)[-_\\s]?error|server (?:is )?busy|provider returned (?:an )?error|resource[-_\\s]?exhausted|upstream (?:connect|connection|request)|request buffer limit while retrying upstream)\\b");
    private static final Pattern NO_BODY_STATUS = re("^4(?:00|13)\\s*(status code)?\\s*\\(no body\\)");

    private static final ObjectMapper JSON = new ObjectMapper();

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        return patterns.stream().anyMatch(p -> p.matcher(text).find());
    }

    private static boolean isPayloadTooLarge(String message) {
        return matchesAny(PAYLOAD_PATTERNS, message);
    }

    private static boolean isMediaLimit(String message) {
        return matchesAny(MEDIA_LIMIT_PATTERNS, message);
    }

    /** Whether a provider message reports that the prompt exceeded the model's context window. */
    public static boolean isContextOverflowMessage(String message) {
        return EXCLUSIONS.stream().noneMatch(p -> p.matcher(message).find())
                && (matchesAny(PATTERNS, message) || NO_BODY_STATUS.matcher(message).find());
    }

    private static boolean nonBlankString(JsonNode node) {
        return node != null && node.isTextual() && Pattern.compile("\\S").matcher(node.asText()).find();
    }

    /**
     * The human-readable message of a common error body layout, in priority order; provider-specific layouts belong
     * in their protocol. Returns null when no layout carries a non-blank message.
     */
    public static String providerErrorMessage(String body) {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (Exception e) {
            return null;
        }
        if (root == null || !root.isObject()) return null;
        JsonNode error = root.get("error");
        if (error != null && error.isObject() && nonBlankString(error.get("message"))) return error.get("message").asText();
        if (nonBlankString(error)) return error.asText();
        if (nonBlankString(root.get("message"))) return root.get("message").asText();
        // AWS services
        if (nonBlankString(root.get("Message"))) return root.get("Message").asText();
        // RFC 9457 problem details
        if (nonBlankString(root.get("detail"))) return root.get("detail").asText();
        JsonNode errors = root.get("errors");
        if (errors != null && errors.isArray() && errors.size() > 0) {
            var messages = new ArrayList<String>();
            for (JsonNode item : errors) {
                if (!item.isObject() || !nonBlankString(item.get("message"))) return null;
                messages.add(item.get("message").asText());
            }
            return messages.get(0);
        }
        return null;
    }

    /** Raw failure facts from the transport or SDK that {@link #classifyProviderFailure} reads. */
    public static final class ProviderFailure {
        private final String message;
        private Integer status;
        private String rawBody;
        private Object data;
        private Errors.HttpContext http;
        private Throwable cause;
        private Long retryAfterMs;
        private Errors.HttpRateLimitDetails rateLimit;

        public ProviderFailure(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }

        public Integer status() {
            return status;
        }

        public ProviderFailure status(Integer status) {
            this.status = status;
            return this;
        }

        /** Raw wire payload, scanned for failure signals that the summary message does not carry. Not shown to users. */
        public String rawBody() {
            return rawBody;
        }

        public ProviderFailure rawBody(String rawBody) {
            this.rawBody = rawBody;
            return this;
        }

        /** Parsed error data some SDKs supply separately from the original response text. */
        public Object data() {
            return data;
        }

        public ProviderFailure data(Object data) {
            this.data = data;
            return this;
        }

        public Errors.HttpContext http() {
            return http;
        }

        public ProviderFailure http(Errors.HttpContext http) {
            this.http = http;
            return this;
        }

        public Throwable cause() {
            return cause;
        }

        public ProviderFailure cause(Throwable cause) {
            this.cause = cause;
            return this;
        }

        public Long retryAfterMs() {
            return retryAfterMs;
        }

        public ProviderFailure retryAfterMs(Long retryAfterMs) {
            this.retryAfterMs = retryAfterMs;
            return this;
        }

        public Errors.HttpRateLimitDetails rateLimit() {
            return rateLimit;
        }

        public ProviderFailure rateLimit(Errors.HttpRateLimitDetails rateLimit) {
            this.rateLimit = rateLimit;
            return this;
        }
    }

    private static boolean isStatus(Integer status, int value) {
        return status != null && status == value;
    }

    private static boolean anyIn(List<String> codes, Set<String> set) {
        return codes.stream().anyMatch(set::contains);
    }

    /** Classifies a failure into its typed {@code Errors} reason; the reason keeps the message, body and HTTP context. */
    public static Errors.AIErrorReason classifyProviderFailure(ProviderFailure input) {
        String message = input.message();
        String body = input.rawBody() == null ? "" : input.rawBody();
        Errors.HttpContext http = input.http();
        Throwable cause = input.cause();
        var rawCodes = new ArrayList<String>();
        rawCodes.addAll(ProviderCodes.providerCodes(input.data()));
        rawCodes.addAll(ProviderCodes.providerCodes(body));
        rawCodes.addAll(ProviderCodes.providerCodes(message));
        Matcher gateway = GATEWAY_CODE_LABEL.matcher(message);
        if (gateway.find()) rawCodes.add(gateway.group(1));
        if (http != null && http.headers() != null)
            rawCodes.addAll(ProviderCodes.awsErrorType(http.headers().get("x-amzn-errortype")));
        List<String> codes = rawCodes.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList();
        // Scan the raw payload too so signals missing from the summary message still classify.
        String text = String.join("\n", List.of(message, body).stream().filter(v -> !v.isEmpty()).toList());
        Integer status = input.status();
        boolean clientScoped = status == null || (status >= 400 && status < 500);
        boolean throttled = codes.contains("throttlingexception");

        boolean mediaStatus = status == null || status == 400 || status == 413 || status == 422;
        if (mediaStatus && !throttled && (anyIn(codes, MEDIA_LIMIT_CODES) || isMediaLimit(text)))
            return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, "media-limit");
        // Check explicit byte-size failures before context-overflow so gateways that wrap a body cap in
        // context_length_exceeded trim inline media before falling back to compaction. Bare 413 stays below so
        // Workers AI token 413s still classify as context-overflow.
        if (!isStatus(status, 429)
                && !throttled
                && (codes.contains("request_too_large") || codes.contains("user_request_timeout") || isPayloadTooLarge(text)))
            return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, "payload-too-large");
        if (clientScoped
                && (codes.contains("context_length_exceeded")
                        || codes.contains("model_context_window_exceeded")
                        // 429 bodies are throttles even when their wording matches an overflow phrase.
                        || (!isStatus(status, 429) && !throttled && isContextOverflowMessage(text))))
            return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, "context-overflow");
        if (isStatus(status, 413)) return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, "payload-too-large");
        if (clientScoped && !isStatus(status, 429) && THINKING_SIGNATURE_TEXT.matcher(message).find())
            return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, "invalid-reasoning");
        if (anyIn(codes, CONTENT_POLICY_CODES)
                || (clientScoped && CONTENT_POLICY_TEXT.matcher(message).find()))
            return new Errors.ContentPolicyError(message, input.rawBody(), http, cause);
        if (isStatus(status, 402)
                || anyIn(codes, QUOTA_CODES)
                || (isStatus(status, 429) && QUOTA_TEXT.matcher(text).find()))
            return new Errors.QuotaExceededError(message, input.rawBody(), http, cause, input.retryAfterMs());
        if (isStatus(status, 401)
                || isStatus(status, 403)
                || anyIn(codes, AUTH_CODES)
                || (isStatus(status, 400) && AUTH_TEXT.matcher(text).find()))
            return new Errors.AuthenticationError(message, input.rawBody(), http, cause);
        if (isStatus(status, 429)
                || codes.stream()
                        .anyMatch(c -> c.contains("rate_limit") || c.equals("too_many_requests") || c.equals("throttlingexception"))
                || RATE_LIMIT_TEXT.matcher(text).find())
            return new Errors.RateLimitError(message, input.rawBody(), http, cause, input.retryAfterMs(), input.rateLimit());
        // Server codes and phrasing only decide when no HTTP status contradicts them: gateways such as OpenCode Zen
        // substitute `server_error` for codes they do not forward, so a 4xx with a server code is still a rejected request.
        if (isStatus(status, 408)
                || isStatus(status, 409)
                || (status != null && status >= 500)
                || ((status == null || status < 400)
                        && ((!anyIn(codes, INVALID_REQUEST_CODES) && SERVER_ERROR_TEXT.matcher(text).find())
                                || codes.stream()
                                        .anyMatch(c -> SERVER_CODES.contains(c) || c.contains("exhausted") || c.contains("unavailable")))))
            return new Errors.ProviderInternalError(message, input.rawBody(), http, cause, input.retryAfterMs());
        if (anyIn(codes, INVALID_REQUEST_CODES)) return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, null);
        // Any remaining 4xx is a deterministic rejection of this request.
        if (status != null && status >= 400 && status < 500)
            return new Errors.InvalidRequestError(message, input.rawBody(), http, cause, null, null);
        return new Errors.UnknownProviderError(message, input.rawBody(), http, cause);
    }
}
