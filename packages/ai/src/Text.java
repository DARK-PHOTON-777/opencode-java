package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.ToolRuntime.PendingCall;
import opencode.ai.route.Client.StreamOptions;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.AnswerCutOffError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Errors.InvalidRequestError;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.ResponseFold;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.MessageInput;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.SystemPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options.GenerationOptionsFields;
import opencode.ai.schema.Options.RequestHttpOptions;
import opencode.ai.schema.Tools.ToolEntry;

/**
 * Upstream {@code ai/src/text.ts}, the namespace {@code export * as Text}: the text request API.
 *
 * <p>TS overloads that differ only by {@code schema} collapse into one Java method: {@code generate}, {@code stream} and
 * {@code loop} return the plain text result when {@code schema} is absent and the object-carrying result when it is
 * set ({@link ObjectResponse} / a {@code finish} whose {@code object} is set), as upstream does. {@code object} and
 * {@code text} are the typed helpers. Sibling modules: {@code opencode.ai.Tool} (tool.ts), {@code opencode.ai.Loop}
 * (loop.ts), {@code opencode.ai.ToolRuntime} (tool-runtime.ts), {@code opencode.ai.ToolUpdates} (tool-updates.ts),
 * {@code opencode.ai.schema.Events} (events.ts), {@code opencode.ai.schema.Errors} (errors.ts), {@code opencode.ai.AI}
 * and {@code opencode.ai.route.Client} (route/client.ts). Those are not on disk yet.
 */
public final class Text {
    private Text() {}

    /** The name of the hidden answer tool for {@code schema} requests. */
    static final String OBJECT_TOOL = "generate_object";

    /**
     * Input accepted by {@code ai.request}, {@code ai.generate}, {@code ai.stream} and {@code ai.compact}. Exactly one of
     * {@code prompt} (a single user message) or {@code messages} (the full conversation) is set. {@code schema}, when set,
     * adds the hidden answer tool.
     */
    public record LLMRequestInput(
            Model model,
            Object system,
            List<Object> tools,
            Object toolChoice,
            Object cache,
            String affinity,
            Boolean includeRaw,
            Object prompt,
            List<Object> messages,
            GenerationOptionsFields generation,
            Map<String, Map<String, Object>> native_,
            RequestHttpOptions http,
            Object apiKey,
            Object schema) {}

    /** Upstream {@code Finish & { object }}: the finish event carrying the decoded object (the sibling Finish has no object). */
    public record FinishWithObject(Finish finish, Object object) implements StreamEvent {
        @Override
        public String type() {
            return "finish";
        }
    }

    /** Upstream {@code Finish} with a new usage and message, as {@code { ...finish, usage, message }}. */
    static Finish withUsageAndMessage(Finish f, Usage usage, AssistantMessage message) {
        return new Finish(f.reason(), f.detail(), f.raw(), usage, message, f.native_());
    }

    /** The reason, detail and raw fields of a finish event, as the response-level finish details. */
    static FinishDetails details(Finish f) {
        return new FinishDetails(f.reason(), f.detail(), f.raw());
    }

    /** A loop's input: a request input whose {@code tools} may run, plus an optional {@code until} predicate. */
    public record LLMLoopInput(LLMRequestInput request, List<Object> tools, Function<List<TextResponse>, Boolean> until) {}

    /** Object answer: the text response (whose message holds the JSON text of the answer) plus the decoded {@code object}. */
    public record ObjectResponse(TextResponse response, Object object) {}

    /** A built request plus its hidden answer tool, when a {@code schema} was given. */
    private record Prepared(LLMRequest request, opencode.ai.Tool output) {}

    /** One completed model call. */
    private record Step(LLMResponse response, Finish finish) {}

    private record LoopContext(
            List<opencode.ai.Tool> tools,
            Function<List<TextResponse>, Boolean> until,
            opencode.ai.Tool output,
            StreamOptions options) {}

    // ------------------------------------------------------------- generate / text / object

    /**
     * Runs one model call. Returns a {@link TextResponse}; with {@code schema}, an {@link ObjectResponse} whose message
     * is the answer as JSON text.
     */
    public static Effect<Object, AIError> generate(LLMRequestInput input, StreamOptions options) {
        return prepare(input).flatMap(prepared -> AI.Service.use(ai -> ai.generate().apply(prepared.request(), options))
                .flatMap(response -> {
                    if (prepared.output() == null) return Effect.<Object, AIError>succeed(response);
                    return decodeObject(prepared.output(), response).map(object -> (Object) new ObjectResponse(
                            new TextResponse(answerAsText(response.message()), response.usage(), response.finish()), object));
                }));
    }

    /**
     * Runs one model call and returns the text of its answer. An answer cut off by the output limit or a content filter
     * fails with an {@code AIError} whose {@code details.partial} holds the text that arrived.
     */
    public static Effect<String, AIError> text(LLMRequestInput input, StreamOptions options) {
        return generate(input, options).flatMap(value -> {
            TextResponse response = (TextResponse) value;
            String answer = Message.text(response.message());
            FinishDetails finish = response.finish();
            if (!finish.reason().equals("length") && !finish.reason().equals("content-filter"))
                return Effect.<String, AIError>succeed(answer);
            String limit = input.generation() == null || input.generation().maxTokens() == null
                    ? "" : " (maxTokens " + input.generation().maxTokens().longValue() + ")";
            boolean length = finish.reason().equals("length");
            AnswerCutOffError reason = new AnswerCutOffError(
                    length
                            ? "The model stopped at its output limit before finishing" + limit
                            : "A content filter stopped the model before it finished"
                                    + (finish.detail() != null ? ": " + finish.detail() : ""),
                    null, null, null,
                    length ? "output-limit" : "content-filter",
                    answer,
                    finish.raw(),
                    finish.detail(),
                    length && input.generation() != null && input.generation().maxTokens() != null
                            ? input.generation().maxTokens().longValue() : null);
            return Effect.<String, AIError>fail(new AIError(reason, response));
        });
    }

    /** Runs one model call that must answer with {@code schema}, and returns the decoded value. */
    public static Effect<Object, AIError> object(LLMRequestInput input, StreamOptions options) {
        return generate(input, options).map(value -> ((ObjectResponse) value).object());
    }

    // ------------------------------------------------------------- stream / loop

    /**
     * Streams one model call. The {@code finish} event carries the assistant message and usage; with {@code schema}, also
     * the decoded {@code object}.
     */
    public static Stream<StreamEvent, AIError> stream(LLMRequestInput input, StreamOptions options) {
        return Stream.unwrap(prepare(input).map(prepared ->
                stepStream(prepared.request(), null, options,
                        step -> finishStep(step, step.response().usage(), prepared.output()))));
    }

    /**
     * Streams model calls, running the model's tool calls between them, until a step has no client-executed tool calls,
     * hits the output token limit, or {@code until} returns {@code true}. Tool calls whose input is not valid JSON get an
     * error result so the model can retry. A forced {@code toolChoice} applies to the first step only. Each step is
     * wrapped in {@code step-start} and {@code step-finish}; one {@code finish} ends the loop with the final step's reason
     * and message and the usage summed across steps. With {@code schema}, the model ends by calling the hidden answer tool.
     */
    public static Stream<StreamEvent, AIError> loop(LLMLoopInput input, StreamOptions options) {
        LLMRequestInput rest = input.request();
        // Upstream prepare({ ...rest, tools }): the loop's tools join the request, so duplicate names are checked here.
        LLMRequestInput withTools = new LLMRequestInput(rest.model(), rest.system(), input.tools(), rest.toolChoice(),
                rest.cache(), rest.affinity(), rest.includeRaw(), rest.prompt(), rest.messages(), rest.generation(),
                rest.native_(), rest.http(), rest.apiKey(), rest.schema());
        return Stream.unwrap(prepare(withTools).map(prepared -> driveLoop(
                new LoopContext(runnableTools(input.tools() == null ? List.of() : input.tools(), rest.messages()),
                        input.until(), prepared.output(), options),
                prepared.request(), List.of(), null)));
    }

    /**
     * Tools that {@code Message.tools(...)} adds run like top-level ones; a later change with the same name replaces or
     * removes them. Upstream {@code runnableTools}: fold the system tool changes in order, then keep the executable tools.
     */
    private static List<opencode.ai.Tool> runnableTools(List<Object> tools, List<Object> messages) {
        List<Object> current = new ArrayList<>(tools);
        for (Object message : messages == null ? List.<Object>of() : messages) {
            if (!(message instanceof MessageInput m) || !"system".equals(m.role()) || m.tools() == null) continue;
            List<String> remove = new ArrayList<>();
            if (m.tools().remove() != null) for (Object item : m.tools().remove()) remove.add(removedName(item));
            List<Object> add = m.tools().add() == null ? List.of() : m.tools().add();
            current = ToolUpdates.foldTools(current, add, remove, Text::nameOf);
        }
        List<opencode.ai.Tool> out = new ArrayList<>();
        for (Object item : current) if (opencode.ai.Tool.isTool(item)) out.add((opencode.ai.Tool) item);
        return out;
    }

    /**
     * Streams one model call. Its {@code finish} is held back: {@code after} gets the completed step and streams what
     * follows it. With {@code index}, the step's events are wrapped in {@code step-start} and {@code step-finish}.
     * {@code step-start} waits for the step's first event, so a call that fails before producing any has none.
     */
    private static Stream<StreamEvent, AIError> stepStream(
            LLMRequest request,
            Integer index,
            StreamOptions options,
            Function<Step, Stream<StreamEvent, AIError>> after) {
        return Stream.suspend(() -> {
            // Mutable per-call state, kept in one holder so it is fresh for each subscription.
            ResponseFold.State[] state = {ResponseFold.empty()};
            Finish[] finish = {null};
            boolean[] started = {false};
            return Stream.unwrap(AI.Service.use(ai -> Effect.<Stream<StreamEvent, AIError>, AIError>succeed(
                    ai.stream().apply(request, options))))
                    .tap(event -> Effect.<Object, AIError>sync(() -> {
                        state[0] = ResponseFold.reduce(state[0], event);
                        if (event.type().equals("finish")) finish[0] = (Finish) event;
                        return null;
                    }))
                    .filter(event -> !event.type().equals("finish"))
                    .mapConcat(event -> {
                        if (index == null || started[0]) return List.of(event);
                        started[0] = true;
                        return List.of(StreamEvent.stepStart(index), event);
                    })
                    .mapError(error -> Errors.withPartial(error, ResponseFold.partial(state[0])))
                    .concat(Stream.suspend(() -> {
                        LLMResponse response = ResponseFold.complete(state[0]);
                        if (response == null || finish[0] == null) return Stream.empty();
                        Stream<StreamEvent, AIError> next = after.apply(new Step(response, finish[0]));
                        if (index == null) return next;
                        StreamEvent stepFinish = StreamEvent.stepFinish(index, ResponseFold.finish(details(finish[0])),
                                finish[0].usage(), finish[0].native_());
                        List<StreamEvent> head = started[0]
                                ? List.of(stepFinish)
                                : List.of(StreamEvent.stepStart(index), stepFinish);
                        return Stream.concat(Stream.<StreamEvent, AIError>fromIterable(head), next);
                    }));
        });
    }

    /** The {@code finish} that ends a stream or loop: the final step's message, the given usage, and the decoded object. */
    private static Stream<StreamEvent, AIError> finishStep(Step step, Usage usage, opencode.ai.Tool output) {
        return Stream.fromEffect(finishStepEffect(step, usage, output));
    }

    private static Effect<StreamEvent, AIError> finishStepEffect(Step step, Usage usage, opencode.ai.Tool output) {
        Finish event = withUsageAndMessage(step.finish(), usage, step.response().message());
        if (output == null) return Effect.succeed(event);
        return decodeObject(output, stepResult(step.response())).map(object ->
                new FinishWithObject(withUsageAndMessage(step.finish(), usage,
                        answerAsText(step.response().message())), object));
    }

    private static Stream<StreamEvent, AIError> driveLoop(
            LoopContext context, LLMRequest request, List<TextResponse> steps, Usage usage) {
        return stepStream(request, steps.size(), context.options(), step -> {
            Usage total = Loop.addUsage(usage, step.response().usage());
            List<PendingCall> calls = Loop.pendingCalls(step.response(),
                    context.output() == null ? null : OBJECT_TOOL);
            List<TextResponse> done = new ArrayList<>(steps);
            done.add(stepResult(step.response()));
            opencode.ai.Tool output = context.output();
            // An answer alongside other calls ends the loop too, once every call in the step has its result. An answer
            // with invalid JSON input has an error instead of a result, and the model retries it.
            boolean answered = output != null && calls.stream()
                    .anyMatch(item -> item.call().name().equals(OBJECT_TOOL) && item.result() != null);
            if (answered) {
                return Stream.unwrap(decodeObject(output, stepResult(step.response())).flatMap(object ->
                        ToolRuntime.runTools(context.tools(), calls).map(results -> {
                            Finish finish = withUsageAndMessage(step.finish(), total,
                                    Loop.stepAssistant(step.response(), calls));
                            List<StreamEvent> events = new ArrayList<>();
                            for (DispatchResult result : results) events.addAll(result.events());
                            events.add(new FinishWithObject(finish, object));
                            return Stream.fromIterable(events);
                        })));
            }
            if (calls.isEmpty() || context.until() != null && context.until().apply(done))
                return finishStep(step, total, calls.isEmpty() ? context.output() : null);
            return Stream.unwrap(ToolRuntime.runTools(context.tools(), calls).map(results -> {
                List<StreamEvent> events = new ArrayList<>();
                for (DispatchResult result : results) events.addAll(result.events());
                return Stream.<StreamEvent, AIError>fromIterable(events).concat(driveLoop(context,
                        Loop.nextRequest(request, step.response(), calls, results, context.output() != null),
                        done, total));
            }));
        });
    }

    // ------------------------------------------------------------- request normalization

    /** Normalize text request input into a plain {@code LLMRequest}, with {@code prompt} turned into the one user message. */
    public static LLMRequest request(LLMRequestInput input) {
        boolean hasPrompt = input.prompt() != null;
        boolean hasMessages = input.messages() != null;
        if (hasPrompt == hasMessages)
            throw new AIError(invalidRequest(
                    "Pass exactly one of `prompt` or `messages`, not both or neither"));
        List<Message> messages = new ArrayList<>();
        if (hasPrompt) messages.add(Message.user(input.prompt()));
        else for (Object message : input.messages()) messages.add(Message.make(message));
        List<ToolEntry> tools = new ArrayList<>();
        if (input.tools() != null) for (Object tool : input.tools()) tools.add(opencode.ai.Tool.toEntry(tool));
        return new LLMRequest(
                input.model(),
                input.native_(),
                input.http(),
                input.apiKey(),
                Options.mergeGeneration(input.generation()),
                systemParts(input.system()),
                messages,
                tools,
                input.toolChoice() == null ? null : toolChoice(input.toolChoice()),
                input.cache(),
                input.affinity(),
                input.includeRaw());
    }

    /** A string is always a mode, so a tool named {@code auto} can only be forced with {@code {type: "tool", name}}. */
    private static ToolChoice toolChoice(Object input) {
        if (!(input instanceof String mode)) return ToolChoice.make(input);
        if (mode.equals("auto") || mode.equals("none") || mode.equals("required")) return new ToolChoice.Mode(mode, null);
        throw new AIError(invalidRequest(
                "Unknown tool choice mode \"" + mode + "\"; force a tool with { type: \"tool\", name: \"" + mode + "\" }"));
    }

    @SuppressWarnings("unchecked")
    private static List<SystemPart> systemParts(Object input) {
        List<SystemPart> out = new ArrayList<>();
        if (input == null) return out;
        if (input instanceof String s) out.add(SystemPart.make(s));
        else if (input instanceof SystemPart p) out.add(p);
        else out.addAll((List<SystemPart>) input);
        return out;
    }

    /** The name a tool or tool entry input goes by in {@code Message.tools} changes. */
    private static String nameOf(Object item) {
        if (item instanceof opencode.ai.Tool tool) return tool.name();
        if (item instanceof opencode.ai.schema.Tools.ToolDefinitionInput input) return input.name();
        if (item instanceof opencode.ai.schema.Tools.ToolNamespaceInput input) return input.name();
        if (item instanceof opencode.ai.schema.Tools.ToolNamespaceEntryInput input) return input.name();
        if (item instanceof opencode.ai.schema.Tools.ToolEntry entry) return entry.name();
        return String.valueOf(((Map<?, ?>) item).get("name"));
    }

    /** A removed tool is named either by a string or by a tool with a {@code name}. */
    private static String removedName(Object item) {
        return item instanceof String s ? s : String.valueOf(((Map<?, ?>) item).get("name"));
    }

    /** Builds the request, adding the hidden answer tool when a {@code schema} is given, and checks for duplicate names. */
    private static Effect<Prepared, AIError> prepare(LLMRequestInput input) {
        return MediaModel.tryRequest(() -> {
            opencode.ai.Tool output = input.schema() == null ? null
                    : opencode.ai.Tool.tool(OBJECT_TOOL, "Return the structured result by calling this tool.", input.schema());
            List<Object> tools = input.tools() == null ? List.of() : input.tools();
            LLMRequestInput withAnswer = output == null ? input : new LLMRequestInput(
                    input.model(), input.system(), withTool(tools, output),
                    tools.isEmpty() ? new ToolChoice.Forced("tool", OBJECT_TOOL, null) : new ToolChoice.Mode("required", null),
                    input.cache(), input.affinity(), input.includeRaw(), input.prompt(), input.messages(),
                    input.generation(), input.native_(), input.http(), input.apiKey(), input.schema());
            LLMRequest built = request(withAnswer);
            Set<String> seen = new HashSet<>();
            for (ToolEntry entry : built.tools()) {
                if (!seen.add(entry.name())) throw new IllegalArgumentException("Duplicate tool name: " + entry.name());
            }
            return new Prepared(built, output);
        });
    }

    private static List<Object> withTool(List<Object> tools, Object tool) {
        List<Object> out = new ArrayList<>(tools);
        out.add(tool);
        return out;
    }

    // ------------------------------------------------------------- answer decoding

    /** Answer as text: the forced answer tool's call becomes the JSON text a native JSON mode would have written. */
    private static AssistantMessage answerAsText(AssistantMessage message) {
        List<opencode.ai.schema.Messages.ContentPart> content = new ArrayList<>();
        for (opencode.ai.schema.Messages.ContentPart part : message.content()) {
            if (part instanceof ToolCallPart call && call.name().equals(OBJECT_TOOL))
                content.add(TextPart.make(String.valueOf(opencode.ai.utils.Json.encodeJson(call.input()))));
            else content.add(part);
        }
        return new AssistantMessage(message.id(), "assistant", content, message.native_());
    }

    /** Decodes the answer tool's call into the schema's value; fails typed when the call is missing or invalid. */
    private static Effect<Object, AIError> decodeObject(opencode.ai.Tool output, TextResponse response) {
        ToolCallPart call = Message.toolCalls(response.message()).stream()
                .filter(part -> part.name().equals(OBJECT_TOOL)).findFirst().orElse(null);
        // A cut-off call arrives with truncated or empty input, so its decode error would hide the real cause.
        if (response.finish().reason().equals("length"))
            return Effect.fail(invalid("output hit the token limit before the forced tool call completed", null, response));
        if (call != null)
            return opencode.ai.Tool.compiled(output).decode().apply(call.input())
                    .mapError(error -> invalid("schema decode failed: " + error, null, response));
        return Effect.fail(invalid("model did not call the forced `" + OBJECT_TOOL + "` tool", null, response));
    }

    private static AIError invalid(String message, Throwable cause, TextResponse response) {
        return new AIError(new InvalidProviderOutputError(message, null, null, cause, null, null), response);
    }

    /** An {@code InvalidRequestError} with only a message set. */
    static InvalidRequestError invalidRequest(String message) {
        return new InvalidRequestError(message, null, null, null, null, null);
    }

    private static TextResponse stepResult(LLMResponse response) {
        return ResponseFold.result(response.message(), response.usage(), response.finish());
    }

    /** Compacts a text request: a replacement window, or a checkpoint with {@code mechanism: "trigger"}. */
    public static Effect<Object, AIError> compact(LLMRequestInput input, Map<String, Object> options) {
        return MediaModel.tryRequest(() -> request(input)).flatMap(normalized -> compactRequest(normalized, options));
    }

    private static Effect<Object, AIError> compactRequest(LLMRequest request, Map<String, Object> options) {
        Object mechanism = options == null ? null : options.get("mechanism");
        if ("trigger".equals(mechanism) && opencode.ai.route.Client.canCompact(request, "trigger"))
            return AI.Service.use(client -> client.compact().apply(request, options));
        if ((mechanism == null || "endpoint".equals(mechanism)) && opencode.ai.route.Client.canCompact(request, null))
            return AI.Service.use(client -> client.compact().apply(request, options));
        return Effect.<Object, AIError>fail(opencode.ai.route.Client.unsupportedCompaction(
                (Model) request.model(), mechanism == null ? null : String.valueOf(mechanism)));
    }

}
