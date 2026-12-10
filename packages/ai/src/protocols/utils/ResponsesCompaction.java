package opencode.ai.protocols.utils;

import effect4j.Eff;
import effect4j.Http;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Api;
import opencode.ai.ApiInternal;
import opencode.ai.Media;
import opencode.ai.Model;
import opencode.ai.protocols.OpenResponses;
import opencode.ai.protocols.Shared;
import opencode.ai.route.Auth;
import opencode.ai.route.Client;
import opencode.ai.route.Credential;
import opencode.ai.route.Endpoint;
import opencode.ai.route.Executor;
import opencode.ai.route.ExecutorService;
import opencode.ai.route.transport.HttpTransport;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.CompactionResponse;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.CompactionPart;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.UserMessage;
import opencode.ai.schema.Options;
import opencode.ai.ToolUpdates;
import opencode.ai.EffortUpdates;

/*
 * Port of opencode/packages/ai/src/protocols/utils/responses-compaction.ts (`export * as ResponsesCompaction`).
 *
 * The standalone `/responses/compact` endpoint: a request the endpoint accepts (a smaller wire contract than
 * `/responses`), and a response whose compaction item and replayed messages become the conversation's replacement.
 */
public final class ResponsesCompaction {
    private ResponsesCompaction() {}

    /** Upstream {@code Body}: the request fields `/compact` accepts. */
    static final Schema<Rec> BODY = Schema.struct(
            "model", Schema.string(),
            "input", Schema.array(Schema.unknown()),
            "instructions", Schema.optional(Schema.nullOr(Schema.string())),
            "previous_response_id", Schema.optional(Schema.nullOr(Schema.string())),
            "service_tier", Schema.optional(Schema.nullOr(Schema.string())),
            "reasoning", Schema.optional(Schema.jsonObject()),
            "text", Schema.optional(Schema.jsonObject()),
            "include", Schema.optional(Schema.array(Schema.literals(OpenResponsesOptions.RESPONSE_INCLUDABLES))),
            "parallel_tool_calls", Schema.optional(Schema.bool()),
            "tools", Schema.optional(Schema.array(Schema.jsonObject())),
            "prompt_cache_key", Schema.optional(Schema.nullOr(Schema.string())),
            "prompt_cache_retention", Schema.optional(Schema.nullOr(Schema.string())),
            "prompt_cache_options", Schema.optional(Schema.nullOr(Schema.struct(
                    "mode", Schema.optional(Schema.string()),
                    "ttl", Schema.optional(Schema.string())))));

    private static final Schema<Rec> TEXT = Schema.union(
            OpenResponses.OpenResponsesInputText, OpenResponses.OpenResponsesOutputText);

    private static final Schema<Rec> FILE = Schema.union(
            Schema.struct(
                    "type", Schema.tag("input_file"),
                    "filename", Schema.optional(Schema.string()),
                    "detail", Schema.optional(Schema.string()),
                    "file_url", Schema.string(),
                    "file_data", Schema.optional(Schema.never())),
            Schema.struct(
                    "type", Schema.tag("input_file"),
                    "filename", Schema.optional(Schema.string()),
                    "detail", Schema.optional(Schema.string()),
                    "file_data", Schema.string(),
                    "file_url", Schema.optional(Schema.never())));

    /** Upstream {@code MessageFields}, shared by every message variant. */
    private static Object[] messageFields() {
        return new Object[] {
            "type", Schema.literal("message"),
            "id", Schema.optional(Schema.string()),
            "status", Schema.optional(Schema.string()),
            "phase", Schema.optional(OpenResponses.MessagePhase),
        };
    }

    private static Object[] concat(Object[] head, Object... tail) {
        Object[] out = new Object[head.length + tail.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(tail, 0, out, head.length, tail.length);
        return out;
    }

    /** Upstream {@code Response}: the `/compact` response body. */
    static final Schema<Rec> RESPONSE = Schema.struct(
            "object", Schema.literal("response.compaction"),
            "output", Schema.array(Schema.union(
                    OpenResponses.CompactionItem,
                    OpenResponses.OpenResponsesReasoningItem,
                    Schema.struct(concat(messageFields(),
                            "role", Schema.literal("user"),
                            "content", Schema.array(Schema.union(TEXT, OpenResponses.OpenResponsesInputImage, FILE))
                                    .check(Schema.isMinLength(1)))),
                    Schema.struct(concat(messageFields(),
                            "role", Schema.literal("assistant"),
                            "content", Schema.array(TEXT).check(Schema.isMinLength(1)))),
                    // The system prompt sent as a developer message, echoed back; the next request leads with its own.
                    Schema.struct(concat(messageFields(),
                            "role", Schema.literal("developer"),
                            "content", Schema.unknown())))),
            "usage", Schema.optional(Schema.structWithRest(OpenResponses.OpenResponsesUsage,
                    java.util.List.of(Schema.record(Schema.string(), Schema.unknown())))));

    /**
     * Upstream {@code make}: the compaction operation for an adapter. {@code lowerTools} lowers the request's tools
     * (namespaces flattened) for the body's {@code tools} field.
     */
    public static Client.CompactOperation make(
            OpenResponses.ProviderAdapter adapter, Function<LLMRequest, List<Map<String, Object>>> lowerTools) {
        return (LLMRequest request, ExecutorService.Interface executor, Http.Middleware options) -> Eff.fn(() -> {
            Model model = (Model) request.model();
            Model.LanguageFields fields = model.language();
            Api.Http api = (Api.Http) ApiInternal.internal(fields.api());
            // The standalone compaction endpoint rejects effort updates (`configuration_update`). Every tool goes in
            // top-level `tools`: after compacting a history whose tools were only in `additional_tools`, small models
            // lost track of them more often.
            LLMRequest folded = ToolUpdates.foldToolUpdates(EffortUpdates.stripEffortUpdates(request));
            // The system prompt leads `input` as a developer message, as every step's request does.
            Map<String, Object> native_ = OpenResponses.lowerConversation(folded, adapter);
            Map<String, Object> generation = OpenResponses.lowerGeneration(request);
            List<Map<String, Object>> tools = folded.tools().isEmpty() ? null : lowerTools.apply(folded);

            Map<String, Object> merged = new LinkedHashMap<>(native_);
            putIfNonNull(merged, "service_tier", generation.get("service_tier"));
            putIfNonNull(merged, "reasoning", generation.get("reasoning"));
            putIfNonNull(merged, "text", generation.get("text"));
            putIfNonNull(merged, "include", generation.get("include"));
            putIfNonNull(merged, "parallel_tool_calls", generation.get("parallel_tool_calls"));
            putIfNonNull(merged, "tools", tools);
            putIfNonNull(merged, "prompt_cache_key", generation.get("prompt_cache_key"));
            Rec body;
            try {
                Map<String, Object> overlay = request.http() == null || request.http().body() == null
                        ? Map.of() : request.http().body();
                body = Schema.decodeUnknownSync(BODY, Options.mergeJsonRecords(merged, overlay));
            } catch (RuntimeException error) {
                throw new Eff.Failed(Shared.invalidRequest(String.valueOf(error.getMessage()), error));
            }

            String url = compactURL(Endpoint.render(Client.endpoint(api, request),
                    new Endpoint.Input<>(request, native_)).toString());
            Auth.Definition auth = (Auth.Definition) Credential.resolve(api.auth(), model.auth(), request.apiKey());
            Endpoint.Resolved<Rec, LLMRequest> endpoint = new Endpoint.Resolved<>(null,
                    new Endpoint.PathPart.Literal<>(url), null);
            LLMRequest withoutBody = new LLMRequest(request.model(), request.native_(),
                    request.http() == null ? null : new Options.RequestHttpOptions(request.http().headers(),
                            request.http().timeout(), request.http().query(), null, request.http().encoding(),
                            request.http().tls(), request.http().fetch()),
                    request.apiKey(), request.generation(), request.system(), request.messages(), request.tools(),
                    request.toolChoice(), request.cache(), request.affinity(), request.includeRaw());
            HttpTransport.JsonRequestParts parts = Eff.await(HttpTransport.jsonRequestParts(
                    new opencode.ai.route.transport.Index.TransportPrepareInput<>(body, withoutBody, endpoint, auth,
                            Shared::encodeJson, null, null, null)));
            String encoding = request.http() == null ? null : request.http().encoding();
            Shared.JsonPostRequest post = Shared.jsonPost(new Shared.JsonPostInput(
                    parts.url(), parts.bodyText(), parts.headers(), encoding));
            Http.Request httpRequest = new Http.Request(post.method(), post.url(), post.headers(), post.body());

            ExecutorService.Interface timed = Executor.withTimeout(
                    Executor.withTls(executor, request.http() == null ? null : request.http().tls()),
                    request.http() == null ? null : request.http().timeout());
            Http.Response response = Eff.await(timed.execute(httpRequest,
                    Executor.withFetch(fetchOf(request), options)));
            String text = Eff.await(ExecutorService.responseText(response));
            Api.Http route = api;
            Rec result;
            try {
                result = Schema.decodeUnknownSync(Schema.fromJsonString(RESPONSE), text);
            } catch (RuntimeException cause) {
                throw new Eff.Failed(invalid(route, text, response, "Invalid compaction response", cause));
            }
            List<Map<String, Object>> output = recs(result.get("output"));
            if (output.stream().noneMatch(item -> "compaction".equals(item.get("type")))) {
                throw new Eff.Failed(invalid(route, text, response, "Compaction response did not contain a checkpoint", null));
            }
            List<Message> replacement = new ArrayList<>();
            for (Map<String, Object> item : output) {
                if ("message".equals(item.get("type")) && "developer".equals(item.get("role"))) continue;
                replacement.add(toMessage(item, model));
            }
            return new CompactionResponse(replacement,
                    OpenResponses.mapUsage(castMapOrNull(result.get("usage")), OpenResponses.metadataKey(model)));
        });
    }

    /** Upstream {@code url.pathname += "/compact"}: the endpoint URL with `/compact` after its path, query kept. */
    static String compactURL(String url) {
        int q = url.indexOf('?');
        String head = q < 0 ? url : url.substring(0, q);
        String tail = q < 0 ? "" : url.substring(q);
        return head.replaceAll("/$", "") + "/compact" + tail;
    }

    /** The request's fetch function, when one is set (upstream {@code request.http?.fetch}). */
    @SuppressWarnings("unchecked")
    static Function<Http.Request, Http.Response> fetchOf(LLMRequest request) {
        Object fetch = request.http() == null ? null : request.http().fetch();
        return fetch == null ? null : (Function<Http.Request, Http.Response>) fetch;
    }

    static AIError invalid(Api.Http api, String text, Http.Response response, String message, Throwable cause) {
        return new AIError(new InvalidProviderOutputError(message, text, ExecutorService.responseHttp(response), cause,
                null, api.name()));
    }

    /** Upstream {@code toMessage}: one replayed output item as a conversation message. */
    static Message toMessage(Map<String, Object> item, Model model) {
        String key = OpenResponses.metadataKey(model);
        if ("compaction".equals(item.get("type"))) {
            CompactionPart part = CompactionPart.make(model.provider(), (String) item.get("id"),
                    (String) item.get("encrypted_content"), null, false);
            return Message.assistant(List.of(part));
        }
        if ("reasoning".equals(item.get("type"))) {
            List<Map<String, Object>> summary = recs(item.get("summary"));
            if (summary.isEmpty()) summary = List.of(Map.of("text", ""));
            List<ContentPart> parts = new ArrayList<>();
            for (Map<String, Object> part : summary) {
                Map<String, Map<String, Object>> native_ = Map.of(key, nativeMap(
                        "itemId", item.get("id"), "reasoningEncryptedContent", item.get("encrypted_content")));
                parts.add(new ReasoningPart("reasoning", (String) part.get("text"), null, null, native_));
            }
            return Message.assistant(parts);
        }
        Map<String, Map<String, Object>> native_ = Map.of(key, nativeMap(
                "itemId", item.get("id"), "type", item.get("type"), "status", item.get("status"),
                "phase", item.get("phase")));
        List<ContentPart> content = new ArrayList<>();
        for (Map<String, Object> part : recs(item.get("content"))) {
            String type = (String) part.get("type");
            if ("input_text".equals(type) || "output_text".equals(type)) {
                content.add(TextPart.make((String) part.get("text")));
            } else if ("input_image".equals(type)) {
                content.add(MediaPart.make(replayMedia((String) part.get("image_url"), "image/*"), null, null,
                        part.get("detail") == null ? null
                                : Map.of(key, nativeMap("detail", part.get("detail")))));
            } else {
                String fileURL = (String) part.get("file_url");
                String value = fileURL != null ? fileURL : (String) part.get("file_data");
                content.add(MediaPart.make(replayMedia(value, "application/octet-stream"),
                        (String) part.get("filename"), null,
                        part.get("detail") == null ? null : Map.of(key, nativeMap("detail", part.get("detail")))));
            }
        }
        if ("assistant".equals(item.get("role"))) return new AssistantMessage(null, "assistant", content, native_);
        return new UserMessage(null, "user", content, native_);
    }

    /** Replayed compaction items carry either a data URL or a remote URL; the data URL's own type wins when present. */
    static Media.Asset replayMedia(String value, String fallbackType) {
        Media.Asset parsed = Media.parseDataUrl(value, null);
        if (parsed != null) return parsed;
        return value.matches("^https?://.*")
                ? Media.url(value, fallbackType, null)
                : Media.base64(value, fallbackType, null);
    }

    /** A native-options entry with its keys in the given order; null values are kept (JSON null). */
    static Map<String, Object> nativeMap(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> recs(Object value) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (value instanceof List<?> list) for (Object item : list) out.add((Map<String, Object>) item);
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMapOrNull(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private static void putIfNonNull(Map<String, Object> target, String key, Object value) {
        if (value != null) target.put(key, value);
    }
}
