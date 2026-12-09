package opencode.ai;

import effect4j.Effect;
import java.util.List;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Tools.ToolOutput;
import opencode.ai.schema.Tools.ToolResultValue;

/**
 * Port of {@code ai/src/tool-runtime.ts}: executes one canonical tool call without owning provider IO or continuation.
 *
 * <p>The model gets back an error result for a call it got wrong or a {@link ToolFailure}. A value that breaks the
 * tool's own output schema is a bug in the tool, so it fails with an {@link AIError} instead.
 */
public final class ToolRuntime {
    private ToolRuntime() {}

    /** Upstream {@code ToolSettlement}: the result the model gets back, and its output when there is one. */
    public record ToolSettlement(ToolResultValue result, ToolOutput output) {}

    /** Upstream {@code DispatchResult}: a settlement plus the {@code tool-result} stream event it produced. */
    public record DispatchResult(ToolResultValue result, ToolOutput output, List<StreamEvent> events) {}

    /**
     * A call the loop answers after a step. With {@code error} or {@code result} set, it is not run and the model gets
     * that back.
     */
    public record PendingCall(ToolCallPart call, String error, ToolResultValue result) {
        public PendingCall(ToolCallPart call) {
            this(call, null, null);
        }
    }

    /** Upstream {@code dispatch}: runs {@code call} against {@code tools} and settles it. */
    public static Effect<DispatchResult, AIError> dispatch(List<Tool> tools, ToolCallPart call) {
        String name = call.namespace() == null ? call.name() : call.namespace() + "." + call.name();
        Tool tool = tools.stream().filter(item -> item.name().equals(name)).findFirst().orElse(null);
        if (tool == null)
            return Effect.succeed(result(call, error("No tool named \"" + name
                    + "\" is currently available. Please use a tool from the available tool list."), null));
        if (tool.execute() == null)
            return Effect.succeed(result(call, error("Tool has no execute handler: " + name), null));
        return decodeAndExecute(tool, call)
                .map(settled -> result(call, settled.result(), settled.output()))
                .catchAll(failure -> {
                    if (failure instanceof ToolFailure f)
                        return Effect.<DispatchResult, AIError>succeed(result(call, error(f.message()), null));
                    return Effect.<DispatchResult, AIError>fail((AIError) failure);
                });
    }

    /** Run a step's tool calls concurrently, with results in call order. */
    public static Effect<List<DispatchResult>, AIError> runTools(List<Tool> tools, List<PendingCall> calls) {
        return Effect.forEachPar(calls, item -> {
            if (item.error() != null) return Effect.<DispatchResult, AIError>succeed(result(item.call(), error(item.error()), null));
            if (item.result() != null) return Effect.<DispatchResult, AIError>succeed(result(item.call(), item.result(), null));
            return dispatch(tools, item.call());
        });
    }

    /** Decodes the input, runs the handler and encodes its value; failures are {@link ToolFailure} or {@link AIError}. */
    private static Effect<ToolSettlement, Object> decodeAndExecute(Tool tool, ToolCallPart call) {
        Tool.CompiledTool codecs = Tool.compiled(tool);
        return codecs.decode().apply(call.input())
                .mapError(error -> (Object) new ToolFailure("Invalid tool input: " + error))
                .flatMap(decoded -> tool.execute()
                        .run(decoded, new ToolCallContext(call.id(), call.name(), call.namespace()))
                        .mapError(failure -> (Object) failure)
                        .flatMap(value -> codecs.encode().apply(value)
                                .mapError(error -> (Object) new AIError(new InvalidProviderOutputError(
                                        "Tool " + tool.name() + " returned a value that doesn't match its output schema: "
                                                + error, null, null, null, null, null)))
                                .map(encoded -> settle(tool, codecs, decoded, call.id(), encoded))));
    }

    private static ToolSettlement settle(Tool tool, Tool.CompiledTool codecs, Object decoded, String id, Object encoded) {
        if (codecs.legacyResult() && ToolResultValue.isToolResultValue(encoded)) {
            ToolResultValue value = ToolResultValue.make(encoded);
            return new ToolSettlement(value, ToolOutput.fromResultValue(value));
        }
        ToolOutput output = Tool.project(tool, decoded, id, encoded);
        ToolResultValue value = ToolOutput.toResultValue(output);
        return "error".equals(value.type()) ? new ToolSettlement(value, null) : new ToolSettlement(value, output);
    }

    private static ToolResultValue error(String message) {
        return new ToolResultValue("error", message);
    }

    /** Settles a call: the result plus the {@code tool-result} event that carries it. */
    private static DispatchResult result(ToolCallPart call, ToolResultValue value, ToolOutput output) {
        return new DispatchResult(value, output, List.of(new ToolResult(call.id(), call.name(), call.namespace(), value,
                output, call.providerExecuted(), call.native_())));
    }

    private static DispatchResult result(ToolCallPart call, ToolSettlement settlement) {
        return result(call, settlement.result(), settlement.output());
    }
}
