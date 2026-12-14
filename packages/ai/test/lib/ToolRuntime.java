package opencode.ai.lib;

import effect4j.Eff;
import effect4j.Stream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import opencode.ai.Tool;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolCallPartInput;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;
import opencode.ai.schema.Tools.ToolEntry;

/**
 * Port of {@code ai/test/lib/tool-runtime.ts}: a test-owned continuation loop. Production callers own durable history; this
 * runs the tool calls of each step, appends the assistant turn and the tool results, and calls the model again until it
 * stops calling tools or {@code maxSteps} is reached.
 */
public final class ToolRuntime {
    private ToolRuntime() {}

    /** Upstream {@code RunOptions}. A null {@code maxSteps} is 10. */
    public record RunOptions(LLMRequest request, List<Tool> tools, Integer maxSteps) {}

    /**
     * Upstream {@code runTools(options)}: the events of every step (step start, the step's events without its finish, step
     * finish, then tool results), and one finish event at the end.
     */
    public static Stream<StreamEvent, AIError> runTools(RunOptions options) {
        return Stream.unwrap(Eff.<Stream<StreamEvent, AIError>, AIError>fn(() -> Stream.fromIterable(collect(options))));
    }

    private static List<StreamEvent> collect(RunOptions options) {
        int maxSteps = options.maxSteps() == null ? 10 : options.maxSteps();
        Set<String> names = new HashSet<>();
        for (Tool tool : options.tools()) names.add(tool.name());
        LLMRequest request = withTools(options.request(), names, options.tools());
        Usage usage = null;
        List<StreamEvent> events = new ArrayList<>();

        for (int step = 0; step < maxSteps; step++) {
            List<StreamEvent> streamed = Eff.await(Stream.runCollect(Response.protocolStream(request, null)));
            Step state = stepState(streamed);
            usage = addUsage(usage, state.usage());
            events.add(StreamEvent.stepStart(step));
            for (StreamEvent event : streamed) {
                if (!(event instanceof Finish)) events.add(event);
            }
            events.add(StreamEvent.stepFinish(step, state.finish(), state.usage(), state.native_()));

            if (state.toolCalls().isEmpty()) {
                events.add(StreamEvent.finish(state.finish(), usage, null, state.native_()));
                return events;
            }

            List<opencode.ai.ToolRuntime.DispatchResult> dispatched = new ArrayList<>();
            for (ToolCallPart call : state.toolCalls()) {
                dispatched.add(Eff.await(opencode.ai.ToolRuntime.dispatch(options.tools(), call)));
            }
            for (opencode.ai.ToolRuntime.DispatchResult result : dispatched) events.addAll(result.events());

            if (step + 1 >= maxSteps) {
                events.add(StreamEvent.finish(state.finish(), usage, null, state.native_()));
                return events;
            }

            List<Message> messages = new ArrayList<>(request.messages());
            messages.add(Message.assistant(state.assistantContent()));
            for (int i = 0; i < state.toolCalls().size(); i++) {
                ToolCallPart call = state.toolCalls().get(i);
                messages.add(Message.tool(new ToolResultPartInput(call.id(), call.name(), call.namespace(),
                        dispatched.get(i).result(), null, null, null, call.native_(), null)));
            }
            request = copy(request, messages, request.tools());
        }

        return events;
    }

    private static LLMRequest withTools(LLMRequest request, Set<String> names, List<Tool> tools) {
        List<ToolEntry> merged = new ArrayList<>();
        for (ToolEntry tool : request.tools()) if (!names.contains(tool.name())) merged.add(tool);
        merged.addAll(Tool.toDefinitions(tools));
        return copy(request, request.messages(), merged);
    }

    private static LLMRequest copy(LLMRequest r, List<Message> messages, List<ToolEntry> tools) {
        return new LLMRequest(r.model(), r.native_(), r.http(), r.apiKey(), r.generation(), r.system(), messages,
                tools, r.toolChoice(), r.cache(), r.affinity(), r.includeRaw());
    }

    /** What one step produced (upstream {@code stepState}): the assistant content, its calls, and the finish details. */
    record Step(List<ContentPart> assistantContent, List<ToolCallPart> toolCalls, FinishDetails finish, Usage usage,
            Map<String, Map<String, Object>> native_) {}

    /** Upstream {@code stepState(events)}: folds one step's stream into the assistant turn and its pending calls. */
    static Step stepState(List<StreamEvent> events) {
        List<ContentPart> assistantContent = new ArrayList<>();
        List<ToolCallPart> toolCalls = new ArrayList<>();
        String reason = "unknown";
        String detail = null;
        String raw = null;
        Usage usage = null;
        Map<String, Map<String, Object>> native_ = null;

        for (StreamEvent event : events) {
            if (event instanceof opencode.ai.schema.Events.TextDelta d) {
                appendText(assistantContent, false, d.text(), d.native_());
            } else if (event instanceof opencode.ai.schema.Events.ReasoningDelta d) {
                appendText(assistantContent, true, d.text(), d.native_());
            } else if (event instanceof opencode.ai.schema.Events.TextEnd e) {
                appendText(assistantContent, false, "", e.native_());
            } else if (event instanceof opencode.ai.schema.Events.ReasoningEnd e) {
                appendText(assistantContent, true, "", e.native_());
            } else if (event instanceof ToolCall call) {
                ToolCallPart part = ToolCallPart.make(new ToolCallPartInput(call.id(), call.name(), call.namespace(),
                        call.input(), call.providerExecuted(), null, call.native_(), null));
                assistantContent.add(part);
                if (!Boolean.TRUE.equals(call.providerExecuted())) toolCalls.add(part);
            } else if (event instanceof ToolResult result && Boolean.TRUE.equals(result.providerExecuted())
                    && result.result() != null) {
                assistantContent.add(ToolResultPart.make(new ToolResultPartInput(result.id(), result.name(),
                        result.namespace(), result.result(), null, true, null, result.native_(), null)));
            } else if (event instanceof Finish finish) {
                reason = finish.reason();
                detail = finish.detail();
                raw = finish.raw();
                usage = finish.usage();
                native_ = finish.native_();
            }
        }
        return new Step(assistantContent, toolCalls, new FinishDetails(reason, detail, raw), usage, native_);
    }

    /** Upstream {@code appendText}: extends the last part of the same kind, or starts a new one. */
    private static void appendText(List<ContentPart> content, boolean reasoning, String text,
            Map<String, Map<String, Object>> native_) {
        ContentPart last = content.isEmpty() ? null : content.get(content.size() - 1);
        if (!reasoning && last instanceof TextPart t) {
            content.set(content.size() - 1, new TextPart(t.type(), t.text() + text, t.cache(),
                    native_ != null ? native_ : t.native_()));
            return;
        }
        if (reasoning && last instanceof ReasoningPart r) {
            content.set(content.size() - 1, new ReasoningPart(r.type(), r.text() + text, r.encrypted(), r.cache(),
                    native_ != null ? native_ : r.native_()));
            return;
        }
        content.add(reasoning
                ? new ReasoningPart("reasoning", text, null, null, native_)
                : new TextPart("text", text, null, native_));
    }

    /** Upstream {@code addUsage}: sums each token count, keeping undefined only when both sides are undefined. */
    static Usage addUsage(Usage left, Usage right) {
        if (left == null) return right;
        if (right == null) return left;
        return new Usage(null,
                sum(left.inputTokens(), right.inputTokens()),
                sum(left.outputTokens(), right.outputTokens()),
                sum(left.nonCachedInputTokens(), right.nonCachedInputTokens()),
                sum(left.cacheReadInputTokens(), right.cacheReadInputTokens()),
                sum(left.cacheWriteInputTokens(), right.cacheWriteInputTokens()),
                sum(left.reasoningTokens(), right.reasoningTokens()),
                sum(left.totalTokens(), right.totalTokens()),
                null, null, null, null, null, null, null);
    }

    private static Double sum(Double a, Double b) {
        if (a == null && b == null) return null;
        return (a == null ? 0 : a) + (b == null ? 0 : b);
    }
}
