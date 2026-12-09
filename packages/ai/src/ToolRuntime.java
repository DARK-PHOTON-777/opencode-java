package opencode.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.provider.ChatTypes.ToolCall;
import java.util.List;
import opencode.ai.Tool.ToolCallContext;

/** Port of tool-runtime.ts: dispatch one call, or run a step's calls concurrently. */
public final class ToolRuntime {
    private ToolRuntime() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A call the loop answers after a step. With error or result set, it is not run. */
    public record PendingCall(ToolCall call, String error, String result) {
        public PendingCall(ToolCall call) {
            this(call, null, null);
        }
    }

    public record DispatchResult(String result, boolean isError) {}

    public static Effect<DispatchResult, Object> dispatch(List<Tool> tools, ToolCall call) {
        Tool tool = tools.stream().filter(t -> t.name().equals(call.name())).findFirst().orElse(null);
        if (tool == null) {
            return Effect.succeed(new DispatchResult(
                    "No tool named \"" + call.name()
                            + "\" is currently available. Please use a tool from the available tool list.",
                    true));
        }
        if (tool.execute() == null) {
            return Effect.succeed(new DispatchResult("Tool has no execute handler: " + call.name(), true));
        }
        JsonNode input;
        try {
            String raw = call.argumentsJson();
            input = raw == null || raw.isBlank() ? JSON.createObjectNode() : JSON.readTree(raw);
        } catch (Exception e) {
            return Effect.succeed(new DispatchResult("Invalid tool input: " + e.getMessage(), true));
        }
        final JsonNode parsed = input;
        return Effect.<DispatchResult, Object>suspend(() -> tool.execute()
                .run(parsed, new ToolCallContext(call.id(), call.name()))
                .<DispatchResult, Object>match(f -> new DispatchResult(f.message(), true), s -> new DispatchResult(s, false)));
    }

    /** Run a step's tool calls concurrently, with results in call order. */
    public static Effect<List<DispatchResult>, Object> runTools(List<Tool> tools, List<PendingCall> calls) {
        return Effect.forEachPar(calls, item -> {
            if (item.error() != null) return Effect.<DispatchResult, Object>succeed(new DispatchResult(item.error(), true));
            if (item.result() != null) return Effect.<DispatchResult, Object>succeed(new DispatchResult(item.result(), false));
            return dispatch(tools, item.call());
        });
    }
}
