package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.ToolRuntime.PendingCall;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.Cost;
import opencode.ai.schema.Events.Experimental;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.ImageMeter;
import opencode.ai.schema.Events.ImageUsage;
import opencode.ai.schema.Events.AudioMeter;
import opencode.ai.schema.Events.AudioUsage;
import opencode.ai.schema.Events.VideoMeter;
import opencode.ai.schema.Events.VideoUsage;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.ResponseFold;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Events.ToolInputError;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.StepFinish;
import opencode.ai.schema.Events.StepStart;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;

/**
 * Port of {@code ai/src/loop.ts}: the step helpers a tool loop is built from, and {@code collect}, which folds a stream
 * of events from {@code stream} or {@code loop} into one result.
 *
 * <p>Upstream's {@code Usage} is {@link Usage} and its {@code ToolCallPart}s are {@link ToolCallPart}; the response's
 * tool calls are read from its {@link ToolCall} events. Errors are typed {@link AIError}; {@code collect} widens its
 * error type to {@code Object} because a stream can fail with the caller's own error type too.
 */
public final class Loop {
    private Loop() {}

    /**
     * Client calls to answer after a step. A call whose input was not valid JSON carries the error the model gets back,
     * so it can retry. None are left when the step hits the output token limit, which may have cut its calls off, or
     * when {@code answerTool} is its only client call. Called alongside other tools, {@code answerTool} gets a success
     * result, so every call in the history has one.
     */
    public static List<PendingCall> pendingCalls(LLMResponse response, String answerTool) {
        if ("length".equals(response.finish().reason())) return List.of();
        List<ToolCallPart> calls = toolCalls(response);
        List<ToolInputError> invalid = response.events().stream()
                .filter(e -> e instanceof ToolInputError)
                .map(e -> (ToolInputError) e)
                .toList();
        if (answerTool != null && invalid.isEmpty() && !calls.isEmpty()
                && calls.stream().allMatch(call -> call.name().equals(answerTool)))
            return List.of();
        List<PendingCall> out = new ArrayList<>();
        for (ToolCallPart call : calls) {
            out.add(call.name().equals(answerTool)
                    ? new PendingCall(call, null, new opencode.ai.schema.Tools.ToolResultValue("text", "Received."))
                    : new PendingCall(call));
        }
        for (ToolInputError event : invalid) {
            out.add(new PendingCall(invalidCall(event), "Invalid tool arguments: the input is not valid JSON. Received: "
                    + event.raw(), null));
        }
        return out;
    }

    /** The response's client-executed tool calls, in order (the provider-executed ones are not run here). */
    static List<ToolCallPart> toolCalls(LLMResponse response) {
        List<ToolCallPart> out = new ArrayList<>();
        for (StreamEvent event : response.events()) {
            if (event instanceof ToolCall call && !Boolean.TRUE.equals(call.providerExecuted())) {
                out.add(new ToolCallPart("tool-call", call.id(), call.name(), call.namespace(), call.input(),
                        call.providerExecuted(), null, call.native_()));
            }
        }
        return out;
    }

    /** The call to replay for input that was not valid JSON. Providers require an object input, so it is empty. */
    static ToolCallPart invalidCall(ToolInputError event) {
        return new ToolCallPart("tool-call", event.id(), event.name(), event.namespace(), Map.of(), null, null, null);
    }

    /** Add the replayed calls for invalid input to the assistant message, so each tool result has its call. */
    static AssistantMessage withInvalidCalls(AssistantMessage message, List<ToolCallPart> calls) {
        if (calls.isEmpty()) return message;
        List<ContentPart> content = new ArrayList<>(message.content());
        content.addAll(calls);
        return new AssistantMessage(message.id(), message.role(), content, message.native_());
    }

    /** The step's assistant message, with the replayed calls for invalid input. */
    public static AssistantMessage stepAssistant(LLMResponse response, List<PendingCall> calls) {
        List<ToolCallPart> replayed = calls.stream().filter(item -> item.error() != null).map(PendingCall::call).toList();
        return withInvalidCalls(response.message(), replayed);
    }

    /** The step's assistant message followed by one tool message per call, in call order. */
    public static List<Message> stepMessages(LLMResponse response, List<PendingCall> calls, List<DispatchResult> results) {
        List<Message> out = new ArrayList<>();
        out.add(stepAssistant(response, calls));
        for (int i = 0; i < calls.size(); i++) {
            ToolCallPart call = calls.get(i).call();
            out.add(Message.tool(new ToolResultPartInput(call.id(), call.name(), call.namespace(), results.get(i).result(),
                    null, call.providerExecuted(), null, call.native_(), null)));
        }
        return out;
    }

    /**
     * The request for the step after {@code response}, with its messages and tool results appended. A caller's forced
     * {@code toolChoice} applies to the first step only; with {@code keepForcedChoice} (the answer tool's) it stays.
     */
    public static LLMRequest nextRequest(LLMRequest request, LLMResponse response, List<PendingCall> calls,
            List<DispatchResult> results, boolean keepForcedChoice) {
        ToolChoice choice = request.toolChoice();
        ToolChoice next = choice;
        if (!keepForcedChoice && choice != null && (choice instanceof ToolChoice.Forced
                || (choice instanceof ToolChoice.Mode m && "required".equals(m.type())))) {
            next = new ToolChoice.Mode("auto", choice.disableParallelToolUse());
        }
        List<Message> messages = new ArrayList<>(request.messages());
        messages.addAll(stepMessages(response, calls, results));
        return new LLMRequest(request.model(), request.native_(), request.http(), request.apiKey(), request.generation(),
                request.system(), messages, request.tools(), next, request.cache(), request.affinity(),
                request.includeRaw());
    }

    /** Sum usage across steps. */
    public static Usage addUsage(Usage total, Usage step) {
        if (total == null || step == null) return total != null ? total : step;
        return new Usage(
                // Context size describes the latest call, not a running total.
                step.contextTokens() != null ? step.contextTokens() : total.contextTokens(),
                addCount(total.inputTokens(), step.inputTokens()),
                addCount(total.outputTokens(), step.outputTokens()),
                addCount(total.nonCachedInputTokens(), step.nonCachedInputTokens()),
                addCount(total.cacheReadInputTokens(), step.cacheReadInputTokens()),
                addCount(total.cacheWriteInputTokens(), step.cacheWriteInputTokens()),
                addCount(total.reasoningTokens(), step.reasoningTokens()),
                addCount(total.totalTokens(), step.totalTokens()),
                addCount(total.webSearches(), step.webSearches()),
                addImage(total.image(), step.image()),
                addAudio(total.audio(), step.audio()),
                addVideo(total.video(), step.video()),
                addExperimental(total.experimental(), step.experimental()),
                addCost(total.cost(), step.cost()),
                null);
    }

    // A total is the host's charge only when every step's is.
    static Cost addCost(Cost left, Cost right) {
        if (left == null || right == null) return left != null ? left : right;
        return new Cost(left.usd() + right.usd(),
                "provider".equals(left.source()) && "provider".equals(right.source()) ? "provider" : "estimate");
    }

    static Double addCount(Double left, Double right) {
        if (left == null && right == null) return null;
        return (left == null ? 0 : left) + (right == null ? 0 : right);
    }

    static Experimental addExperimental(Experimental left, Experimental right) {
        if (left == null || right == null) return left != null ? left : right;
        return new Experimental(addCount(left.inputCharacters(), right.inputCharacters()),
                addCount(left.planCredits(), right.planCredits()));
    }

    static ImageUsage addImage(ImageUsage left, ImageUsage right) {
        if (left == null || right == null) return left != null ? left : right;
        return new ImageUsage(addImageMeter(left.input(), right.input()), addImageMeter(left.output(), right.output()));
    }

    static ImageMeter addImageMeter(ImageMeter left, ImageMeter right) {
        if (left == null || right == null) return left != null ? left : right;
        return new ImageMeter(addCount(left.tokens(), right.tokens()), addCount(left.images(), right.images()),
                addCount(left.megapixels(), right.megapixels()));
    }

    static AudioUsage addAudio(AudioUsage left, AudioUsage right) {
        if (left == null || right == null) return left != null ? left : right;
        return new AudioUsage(addAudioMeter(left.input(), right.input()), addAudioMeter(left.output(), right.output()));
    }

    static AudioMeter addAudioMeter(AudioMeter left, AudioMeter right) {
        if (left == null || right == null) return left != null ? left : right;
        return new AudioMeter(addCount(left.tokens(), right.tokens()), addCount(left.seconds(), right.seconds()));
    }

    static VideoUsage addVideo(VideoUsage left, VideoUsage right) {
        if (left == null || right == null) return left != null ? left : right;
        return new VideoUsage(addVideoMeter(left.input(), right.input()), addVideoMeter(left.output(), right.output()));
    }

    static VideoMeter addVideoMeter(VideoMeter left, VideoMeter right) {
        if (left == null || right == null) return left != null ? left : right;
        return new VideoMeter(addCount(left.tokens(), right.tokens()), addCount(left.seconds(), right.seconds()));
    }

    /** The result of {@link #collect}: every step of a stream folded into one value. */
    public record Collected(
            /** The final step's assistant message, the same one the terminal {@code finish} carries. */
            AssistantMessage message,
            /** One response per model call, in order. */
            List<TextResponse> steps,
            /** Each step's assistant message followed by its tool results, ready to append to the request's messages. */
            List<Message> messages,
            /** Usage from the terminal {@code finish}, summed across steps for a loop. */
            Usage usage,
            FinishDetails finish) {}

    /** Mutable fold state for {@link #collect}. */
    private static final class CollectState {
        final List<TextResponse> steps = new ArrayList<>();
        final List<Message> messages = new ArrayList<>();
        ResponseFold.State step = ResponseFold.empty();
        // Only {@code loop} emits step events. Between a step-finish and the next step-start, tool results come from the
        // loop running tools, and the terminal finish follows a step that is already closed.
        boolean betweenSteps;
        // The last step's assistant message, and its calls with invalid input that the loop may answer.
        int assistant = -1;
        List<ToolCallPart> invalid = List.of();
        Finish finish;
    }

    /** Run a stream from {@code stream} or {@code loop} to the end and fold its events into the final result. */
    public static <E> Effect<Collected, Object> collect(Stream<StreamEvent, E> events) {
        return Effect.suspend(() -> {
            CollectState st = new CollectState();
            return Stream.runForEach(events, event -> Effect.<Void, E>sync(() -> {
                fold(st, event);
                return null;
            })).mapError(error -> (Object) error).flatMap(ignored -> complete(st));
        });
    }

    private static void fold(CollectState st, StreamEvent event) {
        if (event instanceof Finish finish) {
            if (!st.betweenSteps) close(st, new FinishDetails(finish.reason(), finish.detail(), finish.raw()), finish.usage());
            st.finish = finish;
            return;
        }
        if (event instanceof ToolResult result && st.betweenSteps) {
            ToolCallPart call = st.invalid.stream().filter(item -> item.id().equals(result.id())).findFirst().orElse(null);
            AssistantMessage previous = st.assistant >= 0 && st.messages.get(st.assistant) instanceof AssistantMessage a ? a : null;
            if (call != null && previous != null) st.messages.set(st.assistant, withInvalidCalls(previous, List.of(call)));
            st.messages.add(Message.tool(new ToolResultPartInput(result.id(), result.name(), result.namespace(),
                    result.result(), null, result.providerExecuted(), null, result.native_(), null)));
            return;
        }
        if (event instanceof StepStart) st.betweenSteps = false;
        st.step = ResponseFold.reduce(st.step, event);
        if (!(event instanceof StepFinish finish)) return;
        close(st, new FinishDetails(finish.reason(), finish.detail(), finish.raw()), finish.usage());
        st.betweenSteps = true;
    }

    private static void close(CollectState st, FinishDetails finish, Usage usage) {
        st.steps.add(ResponseFold.result(st.step.message(), usage != null ? usage : st.step.usage(), finish));
        st.messages.add(st.step.message());
        st.assistant = st.messages.size() - 1;
        st.invalid = st.step.events().stream()
                .filter(e -> e instanceof ToolInputError)
                .map(e -> invalidCall((ToolInputError) e))
                .toList();
        st.step = ResponseFold.empty();
    }

    private static Effect<Collected, Object> complete(CollectState st) {
        if (st.finish == null)
            return Effect.fail(new AIError(new InvalidProviderOutputError(
                    "The stream ended without a finish event.", null, null, null, "incomplete-stream", null)));
        // A finish always closes a step first. When it carries the final message, that one replaces the folded message.
        int last = st.steps.size() - 1;
        if (st.finish.message() != null) {
            st.messages.set(st.assistant, st.finish.message());
            TextResponse prior = st.steps.get(last);
            st.steps.set(last, new TextResponse(st.finish.message(), prior.usage(), prior.finish()));
        }
        return Effect.succeed(new Collected(st.steps.get(last).message(), List.copyOf(st.steps), List.copyOf(st.messages),
                st.finish.usage(), ResponseFold.finish(new FinishDetails(st.finish.reason(), st.finish.detail(),
                        st.finish.raw()))));
    }
}
