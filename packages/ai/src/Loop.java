package opencode.ai;

import effect4j.Effect;
import effect4j.provider.ChatTypes.Event;
import effect4j.provider.ChatTypes.Finish;
import effect4j.provider.ChatTypes.Message;
import effect4j.provider.ChatTypes.Request;
import effect4j.provider.ChatTypes.TextDelta;
import effect4j.provider.ChatTypes.ToolCall;
import effect4j.provider.ChatTypes.ToolCallComplete;
import effect4j.provider.ChatTypes.ToolSpec;
import effect4j.provider.ChatTypes.Usage;
import effect4j.provider.OpenAiChatClient;
import effect4j.provider.ProviderError;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.ToolRuntime.PendingCall;

/** Reduced port of loop.ts: stream a model call, run requested tools, feed results back, repeat. */
public final class Loop {
    private Loop() {}

    public interface ChatModel {
        Effect<Finish, ProviderError> stream(Request request, Consumer<Event> onEvent);

        static ChatModel of(OpenAiChatClient c) {
            return c::stream;
        }
    }

    public record Step(String text, List<ToolCall> toolCalls, Finish finish) {}

    public record Result(String text, List<Message> messages, List<Step> steps, Usage usage, Finish finish) {}

    /** Calls to answer after a step; none when the step hit the output token limit. */
    public static List<PendingCall> pendingCalls(Step step) {
        if (step.finish() != null && "length".equals(step.finish().reason())) return List.of();
        return step.toolCalls().stream().map(PendingCall::new).toList();
    }

    /** The step's assistant message followed by one tool message per call, in call order. */
    public static List<Message> stepMessages(Step step, List<PendingCall> calls, List<DispatchResult> results) {
        List<Message> out = new ArrayList<>();
        out.add(Message.assistant(step.text(), step.toolCalls()));
        for (int i = 0; i < calls.size(); i++) {
            out.add(Message.tool(calls.get(i).call().id(), results.get(i).result()));
        }
        return out;
    }

    public static Usage addUsage(Usage total, Usage step) {
        if (total == null || step == null) return total != null ? total : step;
        return new Usage(total.promptTokens() + step.promptTokens(), total.completionTokens() + step.completionTokens());
    }

    public static Effect<Result, ProviderError> run(
            ChatModel model, Request request, List<Tool> tools, int maxSteps, Consumer<Event> onEvent) {
        List<ToolSpec> specs = new ArrayList<>();
        if (request.tools() != null) specs.addAll(request.tools());
        specs.addAll(Tool.toSpecs(tools));
        Request base = new Request(request.model(), request.messages(), specs, request.temperature(), request.maxTokens());
        return Effect.suspend(() -> step(model, base, tools, maxSteps, onEvent, new State()));
    }

    private static final class State {
        final List<Message> messages = new ArrayList<>();
        final List<Step> steps = new ArrayList<>();
        Usage usage;
    }

    private static Effect<Result, ProviderError> step(
            ChatModel model, Request req, List<Tool> tools, int maxSteps, Consumer<Event> onEvent, State st) {
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        Consumer<Event> sink = e -> {
            if (e instanceof TextDelta d) text.append(d.text());
            else if (e instanceof ToolCallComplete c) calls.add(c.call());
            if (onEvent != null) onEvent.accept(e);
        };
        return model.stream(req, sink).flatMap(finish -> {
            Step step = new Step(text.toString(), List.copyOf(calls), finish);
            st.steps.add(step);
            st.usage = addUsage(st.usage, finish.usage());
            List<PendingCall> pending = pendingCalls(step);
            if (pending.isEmpty()) {
                st.messages.add(Message.assistant(step.text(), step.toolCalls()));
                return Effect.succeed(result(st));
            }
            return ToolRuntime.runTools(tools, pending)
                    .<ProviderError>mapError(e -> new ProviderError("Tool.Error", String.valueOf(e), null))
                    .flatMap(results -> {
                        List<Message> add = stepMessages(step, pending, results);
                        st.messages.addAll(add);
                        if (st.steps.size() >= maxSteps) return Effect.succeed(result(st));
                        List<Message> next = new ArrayList<>(req.messages());
                        next.addAll(add);
                        Request nr = new Request(req.model(), next, req.tools(), req.temperature(), req.maxTokens());
                        return step(model, nr, tools, maxSteps, onEvent, st);
                    });
        });
    }

    private static Result result(State st) {
        Step last = st.steps.get(st.steps.size() - 1);
        return new Result(last.text(), List.copyOf(st.messages), List.copyOf(st.steps), st.usage, last.finish());
    }
}
