package opencode.ai.route;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Schema;
import effect4j.Stream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import opencode.ai.Api;
import opencode.ai.ApiInternal;
import opencode.ai.AuthSource;
import opencode.ai.CachePolicy;
import opencode.ai.EffortUpdates;
import opencode.ai.Media;
import opencode.ai.Model;
import opencode.ai.ToolHistory;
import opencode.ai.ToolUpdates;
import opencode.ai.protocols.Shared;
import opencode.ai.protocols.utils.ToolSchema;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.route.transport.Index.TransportExecuteOptions;
import opencode.ai.route.transport.Index.TransportExecution;
import opencode.ai.route.transport.Index.TransportPrepareInput;
import opencode.ai.route.transport.Index.TransportRuntime;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecutor;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.AIErrorReason;
import opencode.ai.schema.Errors.AnswerCutOffError;
import opencode.ai.schema.Errors.AuthenticationError;
import opencode.ai.schema.Errors.ContentPolicyError;
import opencode.ai.schema.Errors.HttpContext;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Errors.InvalidRequestError;
import opencode.ai.schema.Errors.JobIncompleteError;
import opencode.ai.schema.Errors.ProviderInternalError;
import opencode.ai.schema.Errors.QuotaExceededError;
import opencode.ai.schema.Errors.RateLimitError;
import opencode.ai.schema.Errors.TimeoutError;
import opencode.ai.schema.Errors.TransportError;
import opencode.ai.schema.Errors.UnknownProviderError;
import opencode.ai.schema.Errors.UnsupportedOperationError;
import opencode.ai.schema.Events;
import opencode.ai.schema.Events.CompactionCheckpointResponse;
import opencode.ai.schema.Events.CompactionResponse;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.ResponseFold;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.SystemMessage;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options.GenerationOptionsFields;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolNamespace;
import opencode.ai.utils.Sanitize;

/**
 * Upstream {@code ai/src/route/client.ts}. Text operations (compact, stream, generate) over a request executor: option
 * merging, policy application, body compilation and stream decoding.
 *
 * <p>TypeScript's model narrowing ({@code model is Model & TriggerModel}) is a runtime check here
 * ({@link #canCompact}); the phantom capability types have no Java equivalent.
 *
 * <p>The request is a {@link LLMRequest} whose {@code model} is a {@link Model}. A model's language API and fields come
 * from {@code Model.fields().get("language")}. Requests are copied with the {@code with*} helpers below, since the
 * records have no copy methods.
 */
public final class Client {
    private Client() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    // ---------------------------------------------------------------------
    // Types
    // ---------------------------------------------------------------------

    /** Text operations over a request executor. */
    public record TextOperations(CompactMethod compact, StreamMethod stream, GenerateMethod generate) {}

    /** {@code StreamOptions}: per-call HTTP middleware and WebSocket channel executor. */
    public record StreamOptions(Http.Middleware http, WebSocketChannelExecutor webSocket) {}

    /** {@code StreamMethod}. */
    @FunctionalInterface
    public interface StreamMethod {
        Stream<StreamEvent, AIError> apply(LLMRequest request, StreamOptions options);
    }

    /** {@code GenerateMethod}. */
    @FunctionalInterface
    public interface GenerateMethod {
        Effect<TextResponse, AIError> apply(LLMRequest request, StreamOptions options);
    }

    /** {@code CompactOperation}: endpoint compaction for a request. */
    @FunctionalInterface
    public interface CompactOperation {
        Effect<CompactionResponse, AIError> apply(LLMRequest request, ExecutorService.Interface executor, Http.Middleware http);
    }

    /** {@code TriggerCompactOperation}: trigger checkpoint for a request. */
    @FunctionalInterface
    public interface TriggerCompactOperation {
        Effect<CompactionCheckpointResponse, AIError> apply(
                LLMRequest request, ExecutorService.Interface executor, TriggerCompactOptions options);
    }

    /** Protocol capabilities, not deployment/model eligibility. */
    public record CompactionOperations(CompactOperation endpoint, TriggerCompactOperation trigger) {}

    /** {@code EndpointCompactOptions}: endpoint mechanism (the default) with HTTP middleware. */
    public record EndpointCompactOptions(String mechanism, Http.Middleware http) {}

    /** {@code TriggerCompactOptions}: trigger mechanism with the stream options. */
    public record TriggerCompactOptions(String mechanism, Http.Middleware http, WebSocketChannelExecutor webSocket) {}

    /** {@code CompactMethod}: dispatches on the options' mechanism (endpoint by default). */
    @FunctionalInterface
    public interface CompactMethod {
        Effect<Object, AIError> apply(LLMRequest request, Object options);
    }

    /**
     * {@code CompactionRequest}: a text request whose model supports explicit compaction. The TS intersection with the
     * endpoint-capable model is checked at runtime by {@link #canCompact}.
     */
    public record CompactionRequest(LLMRequest input, Model model) {}

    /** {@code CheckpointRequest}: a text request whose model supports trigger checkpoints (runtime-checked). */
    public record CheckpointRequest(LLMRequest input, Model model) {}

    /** Output of {@link #compile}. */
    public record CompiledRequest(LLMRequest request, Api.Http api, Object body, Object prepared) {}

    /** One decoded frame: the schema-decoded event with the frame it came from. */
    record FrameEvent(Object event, Object frame) {}

    // ---------------------------------------------------------------------
    // Model access
    // ---------------------------------------------------------------------

    static Model modelOf(LLMRequest request) {
        return (Model) request.model();
    }

    /** A model's language fields (its API, options, capabilities, compatibility and cost). */
    static Model.LanguageFields languageFields(Model model) {
        Object language = model.fields() == null ? null : model.fields().get("language");
        if (language instanceof Model.LanguageFields fields) return fields;
        throw new IllegalStateException(model.provider() + "/" + model.id() + " has no language fields");
    }

    /** The record behind a model's API (upstream {@code API_INTERNAL}). */
    static Api.Any apiOf(Model model) {
        return ApiInternal.internal(languageFields(model).api());
    }

    /** A language model's API, which must be an HTTP route. */
    static Api.Http languageApi(Model model) {
        if (apiOf(model) instanceof Api.Http http) return http;
        throw new IllegalStateException(label(model) + " is not an HTTP language API");
    }

    /** {@code provider/api}, the name errors give a model's API. */
    public static String label(Model model) {
        return model.provider() + "/" + apiOf(model).name();
    }

    /** Whether a model supports compaction through the given mechanism ("endpoint" by default, or "trigger"). */
    public static boolean canCompact(Model model, String mechanism) {
        CompactionOperations compact = apiOf(model) instanceof Api.Http http ? http.compact() : null;
        if ("trigger".equals(mechanism)) return compact != null && compact.trigger() != null;
        if (mechanism != null && !"endpoint".equals(mechanism)) return false;
        return compact != null && compact.endpoint() != null;
    }

    /** {@code canCompact(request, options)}: the request's model. */
    public static boolean canCompact(LLMRequest request, String mechanism) {
        return canCompact(modelOf(request), mechanism);
    }

    /** The failure for a compaction the model cannot serve. */
    public static AIError unsupportedCompaction(Model model, String mechanism) {
        if (mechanism != null && !"endpoint".equals(mechanism) && !"trigger".equals(mechanism))
            return Shared.invalidRequest("Unknown compaction mechanism: " + mechanism);
        boolean trigger = "trigger".equals(mechanism);
        return Shared.unsupportedOperation(trigger ? "compact.trigger" : "compact",
                label(model) + " does not support " + (trigger ? "trigger" : "explicit") + " compaction",
                model.provider(), label(model), null);
    }

    // ---------------------------------------------------------------------
    // Request copies (LLMRequest is a plain record)
    // ---------------------------------------------------------------------

    static LLMRequest withModel(LLMRequest r, Object model) {
        return new LLMRequest(model, r.native_(), r.http(), r.apiKey(), r.generation(), r.system(), r.messages(),
                r.tools(), r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    static LLMRequest withMessages(LLMRequest r, List<Message> messages) {
        return new LLMRequest(r.model(), r.native_(), r.http(), r.apiKey(), r.generation(), r.system(), messages,
                r.tools(), r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    static LLMRequest withTools(LLMRequest r, List<ToolEntry> tools) {
        return new LLMRequest(r.model(), r.native_(), r.http(), r.apiKey(), r.generation(), r.system(), r.messages(),
                tools, r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    static LLMRequest withGeneration(LLMRequest r, GenerationOptionsFields generation) {
        return new LLMRequest(r.model(), r.native_(), r.http(), r.apiKey(), generation, r.system(), r.messages(),
                r.tools(), r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    static LLMRequest withHttp(LLMRequest r, Options.RequestHttpOptions http) {
        return new LLMRequest(r.model(), r.native_(), http, r.apiKey(), r.generation(), r.system(), r.messages(),
                r.tools(), r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    static LLMRequest withNative(LLMRequest r, Map<String, Map<String, Object>> nativeOptions) {
        return new LLMRequest(r.model(), nativeOptions, r.http(), r.apiKey(), r.generation(), r.system(), r.messages(),
                r.tools(), r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    // ---------------------------------------------------------------------
    // Request preparation
    // ---------------------------------------------------------------------

    private static GenerationOptionsFields generationOf(Options.RequestOptions options) {
        if (options == null) return new GenerationOptionsFields(null, null, null, null, null, null, null, null);
        return new GenerationOptionsFields(options.maxTokens(), options.temperature(), options.topP(), options.topK(),
                options.frequencyPenalty(), options.presencePenalty(), options.seed(), options.stop());
    }

    private static GenerationOptionsFields orEmpty(GenerationOptionsFields generation) {
        return generation == null ? generationOf(null) : generation;
    }

    /** Drops the sampling knobs the catalog marks unsupported: a model that rejects one fails the whole request. */
    private static GenerationOptionsFields dropUnsupported(GenerationOptionsFields g, Options.Capabilities caps) {
        if (caps == null) return g;
        return new GenerationOptionsFields(g.maxTokens(),
                Boolean.FALSE.equals(caps.temperature()) ? null : g.temperature(),
                Boolean.FALSE.equals(caps.topP()) ? null : g.topP(),
                Boolean.FALSE.equals(caps.topK()) ? null : g.topK(),
                g.frequencyPenalty(), g.presencePenalty(), g.seed(), g.stop());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Map<String, Map<String, Object>> mergeNative(
            Map<String, Object> modelNative, Map<String, Map<String, Object>> requestNative) {
        return (Map) Options.mergeNativeOptions(modelNative, (Map) requestNative);
    }

    private static LLMRequest resolveRequestOptions(LLMRequest request) {
        List<Message> messages = ToolHistory.normalizeToolHistory(request.messages());
        LLMRequest normalized = messages == request.messages() ? request : withMessages(request, messages);
        Model.LanguageFields language = languageFields(modelOf(normalized));
        Options.RequestOptions modelOptions =
                language.options() instanceof Options.RequestOptions ro ? ro : null;
        Options.Capabilities capabilities =
                language.capabilities() instanceof Options.Capabilities caps ? caps : null;
        // Only a request carries `fetch`; the merge keeps the settings models and routes share.
        Options.HttpOptions modelHttp = modelOptions == null ? null : new Options.HttpOptions(modelOptions.headers(),
                modelOptions.timeout(), modelOptions.query(), modelOptions.body(), modelOptions.encoding(),
                modelOptions.tls());
        Options.RequestHttpOptions requestHttp = normalized.http();
        Options.HttpOptions requestTransport = requestHttp == null ? null : new Options.HttpOptions(
                requestHttp.headers(), requestHttp.timeout(), requestHttp.query(), requestHttp.body(),
                requestHttp.encoding(), requestHttp.tls());
        Options.HttpOptions http = Options.mergeTransport(new Options.TransportOptions(modelHttp),
                new Options.TransportOptions(requestTransport)).http();
        GenerationOptionsFields generation = dropUnsupported(
                Options.mergeGeneration(generationOf(modelOptions), orEmpty(normalized.generation())), capabilities);
        Map<String, Map<String, Object>> nativeOptions = mergeNative(
                modelOptions == null ? null : modelOptions.native_(), normalized.native_());
        Options.RequestHttpOptions merged = http == null ? null : new Options.RequestHttpOptions(http.headers(),
                http.timeout(), http.query(), http.body(), http.encoding(), http.tls(),
                requestHttp == null ? null : requestHttp.fetch());
        return withNative(withHttp(withGeneration(normalized, generation), merged), nativeOptions);
    }

    /** A model with no base URL fails here, before any I/O. */
    private static Effect<LLMRequest, AIError> requireBaseURL(LLMRequest request) {
        Model model = modelOf(request);
        if (Api.baseURL(languageApi(model).baseURL(), model.id()) != null) return Effect.succeed(request);
        return Effect.fail(Shared.invalidRequest(label(model) + " needs a baseURL"));
    }

    /** Where a model whose base URL is read sends its requests. */
    public static Endpoint.Resolved<Object, LLMRequest> endpoint(Api.Http api, LLMRequest request) {
        Object baseURL = Api.baseURL(api.baseURL(), modelOf(request).id());
        return new Endpoint.Resolved<>(baseURL instanceof String s ? s : null, pathOf(api.path()), api.query());
    }

    @SuppressWarnings("unchecked")
    private static Endpoint.PathPart<Object, LLMRequest> pathOf(Object path) {
        if (path instanceof Endpoint.PathPart<?, ?> part) return (Endpoint.PathPart<Object, LLMRequest>) part;
        if (path instanceof Function<?, ?> fn)
            return new Endpoint.PathPart.Fn<>((Function<Endpoint.Input<Object, LLMRequest>, String>) fn);
        return new Endpoint.PathPart.Literal<>(path == null ? "" : String.valueOf(path));
    }

    @SuppressWarnings("unchecked")
    private static Transport<Object, Object, Object> transportOf(Api.Http api) {
        return (Transport<Object, Object, Object>) api.transport();
    }

    @SuppressWarnings("unchecked")
    private static Protocol.Definition<Object, Object, Object, Object> protocolOf(Api.Http api) {
        return (Protocol.Definition<Object, Object, Object, Object>) api.protocol();
    }

    /** Prepares {@code body} for {@code api}'s transport with the API's endpoint, auth and headers. */
    public static Effect<Object, AIError> prepareTransport(
            Api.Http api, Object body, LLMRequest request, StreamOptions options) {
        Model model = modelOf(request);
        Function<LLMRequest, Map<String, String>> headers =
                api.headers() == null ? null : resolved -> api.headers().apply(resolved);
        Auth.Definition auth = (Auth.Definition) Credential.resolve(api.auth(), authSourceOf(model), request.apiKey());
        // The API's headers are supplied to the transport, which merges them with the request's own.
        Http.Middleware middleware = Executor.withFetch(fetchOf(request), options == null ? null : options.http());
        return transportOf(api).prepare(new TransportPrepareInput<>(
                body,
                request,
                endpoint(api, request),
                auth,
                Shared::encodeJson,
                headers,
                middleware,
                options == null ? null : options.webSocket()));
    }

    /** The model's auth source, as {@link Credential#resolve} takes it (null when the model has none). */
    private static AuthSource authSourceOf(Model model) {
        return model.auth() instanceof AuthSource source ? source : null;
    }

    @SuppressWarnings("unchecked")
    private static Function<Http.Request, Http.Response> fetchOf(LLMRequest request) {
        Object fetch = request.http() == null ? null : request.http().fetch();
        return fetch == null ? null : (Function<Http.Request, Http.Response>) fetch;
    }

    /** Deduplicates tools per sibling level: a tool and a namespace may share a name; the last definition wins. */
    private static List<ToolEntry> dedupe(List<ToolEntry> tools) {
        Map<String, ToolEntry> byKey = new LinkedHashMap<>();
        for (ToolEntry tool : tools) byKey.put(typeOf(tool) + ":" + nameOf(tool), tool);
        List<ToolEntry> out = new ArrayList<>();
        for (ToolEntry tool : byKey.values())
            out.add(tool instanceof ToolNamespace ns
                    ? new ToolNamespace(ns.type(), ns.name(), ns.description(), dedupe(ns.tools())) : tool);
        return out;
    }

    private static String typeOf(ToolEntry tool) {
        return tool instanceof ToolDefinition definition ? definition.type() : "namespace";
    }

    private static String nameOf(ToolEntry tool) {
        return tool instanceof ToolDefinition definition ? definition.name() : ((ToolNamespace) tool).name();
    }

    /** Projects each function tool's input schema for the model's sanitizer. Namespaces recurse. */
    private static List<ToolEntry> projectTools(List<ToolEntry> tools, String sanitizer) {
        List<ToolEntry> out = new ArrayList<>();
        for (ToolEntry tool : tools) {
            if (tool instanceof ToolNamespace ns) {
                out.add(new ToolNamespace(ns.type(), ns.name(), ns.description(), projectTools(ns.tools(), sanitizer)));
            } else if (tool instanceof ToolDefinition d && d.inputSchema() != null) {
                out.add(new ToolDefinition(d.type(), d.name(), d.description(),
                        ToolSchema.modelCompatibility(d.inputSchema(), sanitizer), d.outputSchema(), d.freeform(),
                        d.cache(), d.native_()));
            } else {
                out.add(tool);
            }
        }
        return out;
    }

    /** The sanitizer for a model: its compatibility setting, else the protocol default. */
    private static String sanitizerOf(Model model, Api.Http api) {
        Object compatibility = languageFields(model).compatibility();
        String sanitizer = compatibility instanceof Options.LanguageModelCompatibility c ? c.sanitizer() : null;
        return sanitizer != null ? sanitizer : protocolOf(api).sanitizer();
    }

    /**
     * Prepares a request for its model's transport: options merged, tool history and updates planned, policies applied.
     * The API's headers are added when the transport is prepared ({@link #prepareTransport}).
     */
    static LLMRequest prepareRequest(LLMRequest request) {
        LLMRequest original = resolveRequestOptions(request);
        // Sanitizing copies changed records into plain maps; rebuild them so protocols see the record types. The
        // message and tool lists are sanitized on their own, since a whole request record would come back as a map.
        List<?> sanitizedMessages = Sanitize.sanitizeSurrogates(original.messages());
        List<?> sanitizedTools = Sanitize.sanitizeSurrogates(original.tools());
        LLMRequest sanitized = withTools(
                withMessages(original, sanitizedMessages.stream().map(Message::make).toList()),
                sanitizedTools.stream().map(ToolEntry::make).toList());
        String sanitizer = sanitizerOf(modelOf(sanitized), languageApi(modelOf(sanitized)));
        LLMRequest updated = ToolUpdates.planToolUpdates(sanitized);
        LLMRequest projected = ToolUpdates.mapToolUpdates(
                withTools(updated, projectTools(dedupe(updated.tools()), sanitizer)),
                tools -> projectTools(dedupe(tools), sanitizer));
        return CachePolicy.applyCachePolicy(EffortUpdates.applyEffortUpdates(projected));
    }

    /** Names a forced choice may use: top-level and system-added tools, by path or flattened name. */
    private static Set<String> forceableNames(LLMRequest request) {
        List<ToolEntry> all = new ArrayList<>(request.tools());
        for (Message message : request.messages())
            if (message instanceof SystemMessage system && system.tools() != null && system.tools().add() != null)
                all.addAll(system.tools().add());
        Set<String> out = new HashSet<>();
        collectNames(all, List.of(), out);
        return out;
    }

    private static void collectNames(List<ToolEntry> tools, List<String> path, Set<String> out) {
        for (ToolEntry tool : tools) {
            List<String> full = new ArrayList<>(path);
            full.add(nameOf(tool));
            if (tool instanceof ToolNamespace ns) collectNames(ns.tools(), full, out);
            else {
                out.add(String.join(".", full));
                out.add(String.join("_", full));
            }
        }
    }

    /**
     * Prepares a request for its model's transport: validates references and forced choices, builds the body, and
     * prepares the transport request. Upstream {@code compile} ({@code Effect.fn("LLM.compile")}).
     */
    public static Effect<CompiledRequest, AIError> compile(LLMRequest request, StreamOptions options) {
        return Eff.<CompiledRequest, AIError>fn(() -> {
            List<String> references = new ArrayList<>();
            for (Message message : request.messages()) {
                for (ContentPart part : message.content()) {
                    if (part instanceof MediaPart media) {
                        Media.Source source = media.media().source();
                        if (source instanceof Media.UrlSource url) references.add(url.url());
                        else if (source instanceof Media.RefSource ref) references.add(ref.id());
                    } else if (part instanceof ToolResultPart result && result.result() != null
                            && "content".equals(result.result().type())
                            && result.result().value() instanceof List<?> items) {
                        for (Object item : items)
                            if (item instanceof Map<?, ?> file && "file".equals(file.get("type"))
                                    && file.get("uri") instanceof String uri)
                                references.add(uri);
                    }
                }
            }
            if (references.stream().anyMatch(reference -> reference.matches("(?is)^\\s*file:.*")))
                throw new Eff.Failed(Shared.invalidRequest(
                        "Local file references must be read with Media.file(path) before sending"));
            String forced = request.toolChoice() instanceof ToolChoice.Forced f ? f.name() : null;
            if (forced != null && !forceableNames(request).contains(forced))
                throw new Eff.Failed(Shared.invalidRequest(
                        "Tool choice names \"" + forced + "\", which is not one of the request's tools"));
            LLMRequest resolved = prepareRequest(Eff.await(requireBaseURL(request)));
            Api.Http api = languageApi(modelOf(resolved));
            Object body = Eff.await(protocolOf(api).body().from(resolved));
            Object prepared = Eff.await(prepareTransport(api, body, resolved, options));
            return new CompiledRequest(resolved, api, body, prepared);
        });
    }

    /** Test-only projection of the execution compiler; exported from {@code @opencode/ai/testing}. */
    public static Effect<Map<String, Object>, AIError> compileRequest(LLMRequest request) {
        return Eff.<Map<String, Object>, AIError>fn(() -> {
            CompiledRequest compiled = Eff.await(compile(request, null));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("api", compiled.api().name());
            out.put("protocol", compiled.api().protocol().id());
            out.put("model", compiled.request().model());
            out.put("body", compiled.body());
            out.put("metadata", Map.of("transport", compiled.api().transport().id()));
            return out;
        });
    }

    // ---------------------------------------------------------------------
    // Stream decoding
    // ---------------------------------------------------------------------

    private static AIError incompleteStreamError(String route) {
        return new AIError(new InvalidProviderOutputError(
                "The provider response ended unexpectedly.", null, null, null, "incomplete-stream", route));
    }

    /** Coerces a failure payload to an {@link AIError}; other throwables become an unknown provider error. */
    static AIError toAIError(Object error) {
        if (error instanceof AIError aiError) return aiError;
        Throwable cause = error instanceof Throwable t ? t : null;
        return new AIError(new UnknownProviderError(
                cause == null ? String.valueOf(error) : String.valueOf(cause.getMessage()), null, null, cause));
    }

    /** Attaches the HTTP context to a failure's reason (the reason records carry {@code http} as a component). */
    static AIError withHttp(AIError error, HttpContext http) {
        AIErrorReason reason = error.reason();
        AIErrorReason next = switch (reason) {
            case InvalidRequestError e -> new InvalidRequestError(e.message(), e.body(), http, e.cause(), e.parameter(),
                    e.classification());
            case UnsupportedOperationError e -> new UnsupportedOperationError(e.message(), e.body(), http, e.cause(),
                    e.operation(), e.provider(), e.route());
            case AuthenticationError e -> new AuthenticationError(e.message(), e.body(), http, e.cause());
            case RateLimitError e -> new RateLimitError(e.message(), e.body(), http, e.cause(), e.retryAfterMs(),
                    e.rateLimit());
            case QuotaExceededError e -> new QuotaExceededError(e.message(), e.body(), http, e.cause(), e.retryAfterMs());
            case ContentPolicyError e -> new ContentPolicyError(e.message(), e.body(), http, e.cause());
            case ProviderInternalError e -> new ProviderInternalError(e.message(), e.body(), http, e.cause(),
                    e.retryAfterMs());
            case TransportError e -> new TransportError(e.message(), e.body(), http, e.cause(), e.transport(),
                    e.operation(), e.code(), e.url(), e.phase(), e.delivery(), e.recovery(), e.timeout());
            case InvalidProviderOutputError e -> new InvalidProviderOutputError(e.message(), e.body(), http, e.cause(),
                    e.classification(), e.route());
            case UnknownProviderError e -> new UnknownProviderError(e.message(), e.body(), http, e.cause());
            case TimeoutError e -> new TimeoutError(e.message(), e.body(), http, e.cause(), e.timeoutMs());
            case AnswerCutOffError e -> new AnswerCutOffError(e.message(), e.body(), http, e.cause(), e.stop(),
                    e.partial(), e.raw(), e.detail(), e.maxTokens());
            case JobIncompleteError e -> new JobIncompleteError(e.message(), e.body(), http, e.cause(), e.state(),
                    e.jobId());
        };
        return new AIError(next, error.partial());
    }

    /** Appends {@code effect} to the stream's end (the TS {@code Stream.onEnd}). */
    static <A> Stream<A, AIError> onEnd(Stream<A, AIError> stream, Effect<Void, AIError> effect) {
        return Stream.concat(stream, Stream.fromEffect(effect).flatMap(ignored -> Stream.<A, AIError>empty()));
    }

    /** Fails a stream that emits events after its terminal event, or that ends before one. */
    static Stream<StreamEvent, AIError> requireTerminalEvent(String route, Stream<StreamEvent, AIError> events) {
        return Stream.<StreamEvent, AIError>suspend(() -> {
            boolean[] terminal = {false};
            Stream<StreamEvent, AIError> checked = events.mapEffect(event -> {
                // Raw events carry provider frames that may trail the terminal event.
                if (terminal[0] && !"raw".equals(event.type()))
                    return Effect.<StreamEvent, AIError>fail(Shared.eventError(route,
                            "Provider emitted " + event.type() + " after the terminal event", null, null));
                if ("finish".equals(event.type())) terminal[0] = true;
                return Effect.<StreamEvent, AIError>succeed(event);
            });
            return onEnd(checked, Effect.suspend(() -> terminal[0]
                    ? Effect.<Void, AIError>succeed(null)
                    : Effect.<Void, AIError>fail(incompleteStreamError(route))));
        });
    }

    /** JSON text frames are parsed; non-JSON sentinels such as {@code [DONE]} stay strings. */
    static Object rawFrame(Object frame) {
        if (!(frame instanceof String text)) return frame;
        try {
            return Shared.decodeJson(text);
        } catch (IllegalArgumentException notJson) {
            return frame;
        }
    }

    /** Transports may interleave their own marker objects with provider frames; only plain objects count. */
    static boolean isProviderFrame(Object frame) {
        return frame instanceof Map<?, ?>;
    }

    /** Decodes one transport frame with the protocol's event schema, failing with an event error. */
    private static Object decodeFrame(String api, String route, Schema<Object> schema, Object frame) {
        try {
            return Schema.decodeUnknownSync(schema, frame);
        } catch (RuntimeException cause) {
            throw new Eff.Failed(Shared.eventError(api, "Invalid " + route + " stream event",
                    frame instanceof String s ? s : Shared.encodeJson(frame), cause));
        }
    }

    /**
     * Runs a prepared request through {@code api}'s transport and decodes its stream with the API's protocol.
     * Terminal handling, raw events, halt events and HTTP context follow the upstream order.
     */
    public static Stream<StreamEvent, AIError> streamPrepared(
            Api.Http api, Object prepared, LLMRequest request, TransportRuntime runtime, StreamOptions options) {
        Protocol.Definition<Object, Object, Object, Object> protocol = protocolOf(api);
        Protocol.ProtocolStream<Object, Object, Object> protocolStream = protocol.stream();
        String route = label(modelOf(request));
        return Stream.unwrap(Eff.<Stream<StreamEvent, AIError>, AIError>fn(() -> {
            TransportExecution<Object> execution = Eff.await(transportOf(api).execute(prepared, request, runtime,
                    new TransportExecuteOptions(options == null ? null : options.webSocket())));
            Stream<FrameEvent, AIError> events = execution.frames().mapEffect(frame ->
                    Eff.<FrameEvent, AIError>fn(() -> new FrameEvent(
                            decodeFrame(api.name(), route, protocolStream.event(), frame), frame)));
            Predicate<Object> terminal = protocolStream.terminal();
            Stream<FrameEvent, AIError> bounded = terminal == null ? events
                    : events.takeUntil(fe -> terminal.test(fe.event()));
            Stream<StreamEvent, AIError> stream = Stream.<StreamEvent, AIError>suspend(() -> {
                Object[] state = {protocolStream.initial().apply(request)};
                // Failures are already AIError here, so the TS catchCause wrapping is the identity on this channel.
                Stream<StreamEvent, AIError> parsed = bounded.mapEffect(fe ->
                        protocolStream.step().apply(state[0], fe.event()).map(step -> {
                            state[0] = step.state();
                            List<StreamEvent> output = new ArrayList<>(step.events());
                            if (Boolean.TRUE.equals(request.includeRaw()) && isProviderFrame(fe.frame()))
                                output.add(0, new Events.RawEvent(execution.raw() == null
                                        ? rawFrame(fe.frame()) : execution.raw().apply(fe.frame())));
                            return output;
                        })).flatMap(output -> Stream.fromIterable(output));
                Function<Object, Effect<List<StreamEvent>, AIError>> onHalt = protocolStream.onHalt();
                Stream<StreamEvent, AIError> halted = onHalt == null ? parsed
                        : Stream.concat(parsed, Stream.<StreamEvent, AIError>suspend(() -> Stream.unwrap(
                                onHalt.apply(state[0]).map(items -> Stream.<StreamEvent, AIError>fromIterable(items)))));
                return requireTerminalEvent(route, halted);
            });
            Stream<StreamEvent, AIError> mapped = stream.mapError(error -> error.reason().http() != null
                    || execution.http() == null ? error : withHttp(error, execution.http()));
            return execution.complete() == null ? mapped
                    : onEnd(mapped, execution.complete().mapError(Client::toAIError));
        }));
    }

    /** Prices a stream event whose usage arrived: a host's reported charge wins over the model's estimate. */
    static StreamEvent priced(StreamEvent event, Object cost, Object body) {
        if (cost == null) return event;
        if (event instanceof Events.StepFinish step && step.usage() != null && step.usage().cost() == null) {
            return new Events.StepFinish(step.index(), step.reason(), step.detail(), step.raw(),
                    withCost(step.usage(), estimate(cost, step.usage(), body)), step.native_());
        }
        if (event instanceof Events.Finish finish && finish.usage() != null && finish.usage().cost() == null) {
            return new Events.Finish(finish.reason(), finish.detail(), finish.raw(),
                    withCost(finish.usage(), estimate(cost, finish.usage(), body)), finish.message(), finish.native_());
        }
        return event;
    }

    private static Events.Cost estimate(Object cost, Usage usage, Object body) {
        JsonNode costNode = JSON.valueToTree(cost);
        JsonNode usageNode = JSON.valueToTree(usage);
        JsonNode bodyNode = body == null ? null : JSON.valueToTree(body);
        double usd = opencode.ai.Cost.estimateCost(costNode, usageNode,
                opencode.ai.Cost.costFacts(usageNode, bodyNode, Instant.now()));
        return new Events.Cost(usd, "estimate");
    }

    private static Usage withCost(Usage u, Events.Cost cost) {
        return new Usage(u.contextTokens(), u.inputTokens(), u.outputTokens(), u.nonCachedInputTokens(),
                u.cacheReadInputTokens(), u.cacheWriteInputTokens(), u.reasoningTokens(), u.totalTokens(),
                u.webSearches(), u.image(), u.audio(), u.video(), u.experimental(), cost, u.native_());
    }

    /** The model's cost (its pricing data), or null when the model has none. */
    private static Object costOf(Model model) {
        return languageFields(model).cost();
    }

    /** Streams a request through {@code runtime}, pricing the result when the model has prices. */
    private static Stream<StreamEvent, AIError> streamRequestWith(
            TransportRuntime runtime, LLMRequest request, StreamOptions options) {
        return Stream.unwrap(Eff.<Stream<StreamEvent, AIError>, AIError>fn(() -> {
            CompiledRequest compiled = Eff.await(compile(request, options));
            Stream<StreamEvent, AIError> stream = streamPrepared(compiled.api(), compiled.prepared(),
                    compiled.request(), runtime, options);
            Object cost = costOf(modelOf(compiled.request()));
            return cost == null ? stream : stream.map(event -> priced(event, cost, compiled.body()));
        }));
    }

    // ---------------------------------------------------------------------
    // Text operations
    // ---------------------------------------------------------------------

    /** Folds a stream into a text response: the response's message, usage and finish reason. */
    public static GenerateMethod generateWith(StreamMethod stream) {
        return (request, options) -> Eff.<TextResponse, AIError>fn(() -> {
            ResponseFold.State[] state = {ResponseFold.empty()};
            try {
                Eff.await(stream.apply(request, options).runForEach(event -> Effect.<Object, AIError>sync(() -> {
                    state[0] = ResponseFold.reduce(state[0], event);
                    return null;
                })));
            } catch (Eff.Failed failed) {
                throw new Eff.Failed(withPartial(toAIError(failed.error()), ResponseFold.partial(state[0])));
            }
            LLMResponse done = ResponseFold.complete(state[0]);
            if (done != null) return ResponseFold.result(done.message(), done.usage(), done.finish());
            throw new Eff.Failed(withPartial(incompleteStreamError(label(modelOf(request))),
                    ResponseFold.partial(state[0])));
        });
    }

    /** Attaches the output that arrived before a failure. */
    private static AIError withPartial(AIError error, TextResponse partial) {
        return partial == null ? error : new AIError(error.reason(), partial);
    }

    /** Text operations over {@code executor}. */
    public static TextOperations textOperations(ExecutorService.Interface executor) {
        StreamMethod stream = (request, options) -> streamRequestWith(new TransportRuntime(executor), request, options);
        return new TextOperations(compactMethod(executor), stream, generateWith(stream));
    }

    /** Runs compaction through the trigger or endpoint operation, failing typed when the model has neither. */
    private static CompactMethod compactMethod(ExecutorService.Interface executor) {
        return (request, options) -> Effect.<Object, AIError>suspend(() -> {
            Model model = modelOf(request);
            CompactionOperations operations = apiOf(model) instanceof Api.Http http ? http.compact() : null;
            TriggerCompactOperation trigger = operations == null ? null : operations.trigger();
            if (options instanceof TriggerCompactOptions triggerOptions
                    && "trigger".equals(triggerOptions.mechanism()) && trigger != null) {
                return requireBaseURL(request).flatMap(resolved -> trigger
                        .apply(prepareRequest(resolved), executor, triggerOptions).map(x -> (Object) x));
            }
            CompactOperation endpoint = operations == null ? null : operations.endpoint();
            String mechanism = options instanceof EndpointCompactOptions endpointOptions
                    ? endpointOptions.mechanism()
                    : options instanceof TriggerCompactOptions triggerOptions ? triggerOptions.mechanism() : null;
            if ((mechanism == null || "endpoint".equals(mechanism)) && endpoint != null) {
                Http.Middleware http = options instanceof EndpointCompactOptions endpointOptions
                        ? endpointOptions.http() : null;
                return requireBaseURL(request).flatMap(resolved -> endpoint
                        .apply(prepareRequest(resolved), executor, http).map(x -> (Object) x));
            }
            return Effect.<Object, AIError>fail(unsupportedCompaction(model, mechanism));
        });
    }
}
