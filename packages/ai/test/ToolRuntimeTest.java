package opencode.ai;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.test.T;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Tools.ToolResultValue;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code ai/test/tool-runtime.test.ts}, case for case.
 *
 * <p>Only the dispatch-level namespacing case runs: the other cases drive the full step loop through the protocol
 * routes ({@code runTools}, scripted HTTP) or give tools Effect Schema outputs, neither of which the port has yet.
 * Those are kept, disabled, so the case count matches upstream.
 */
class ToolRuntimeTest {
    static final Map<String, Object> OBJECT = Map.of("type", "object");
    static final Map<String, Object> STRING = Map.of("type", "string");

    @Test
    @DisplayName("dispatches namespaced calls by qualified identity")
    void dispatchesNamespacedCallsByQualifiedIdentity() {
        AtomicReference<Tool.ToolCallContext> seen = new AtomicReference<>();
        Tool lookup = Tool.tool("crm.lookup", "Look up a customer.", OBJECT, STRING,
                (Tool.Executor) (input, context) -> {
                    seen.set(context);
                    return Effect.<Object, Tool.ToolFailure>succeed("customer");
                }, null, null);
        Tool unqualified = Tool.tool("lookup", "Unqualified lookup.", OBJECT);
        ToolCallPart call = new ToolCallPart("tool-call", "call_1", "lookup", "crm", Map.of(), null, null, null);
        DispatchResult result = T.run(ToolRuntime.dispatch(List.of(lookup, unqualified), call));

        expect(result.result()).toEqual(new ToolResultValue("text", "customer"));
        expect(seen.get()).toEqual(new Tool.ToolCallContext("call_1", "lookup", "crm"));
        expect(result.events().size()).toBe(1);
        ToolResult event = (ToolResult) result.events().get(0);
        expect(event.type()).toBe("tool-result");
        expect(event.namespace()).toBe("crm");
        expect(event.name()).toBe("lookup");
    }

    @Test
    @DisplayName("uses the selected model route when adding runtime tools")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void usesTheSelectedModelRouteWhenAddingRuntimeTools() {}

    @Test
    @DisplayName("sends tool-call history and request options on the follow-up request")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void sendsToolCallHistoryAndRequestOptionsOnTheFollowUpRequest() {}

    @Test
    @DisplayName("dispatches a tool call, appends results, and resumes streaming")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void dispatchesAToolCallAppendsResultsAndResumesStreaming() {}

    @Test
    @DisplayName("projects encoded typed tool success into canonical model content")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void projectsEncodedTypedToolSuccessIntoCanonicalModelContent() {}

    @Test
    @DisplayName("preserves provider metadata on dispatched tool results")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void preservesProviderMetadataOnDispatchedToolResults() {}

    @Test
    @DisplayName("uses the narrow default projection for encoded typed success")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void usesTheNarrowDefaultProjectionForEncodedTypedSuccess() {}

    @Test
    @DisplayName("sends model media while keeping the encoded result")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void sendsModelMediaWhileKeepingTheEncodedResult() {}

    @Test
    @DisplayName("models canonical tool files with URIs")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void modelsCanonicalToolFilesWithUris() {}

    @Test
    @DisplayName("preserves canonical tool file URIs")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void preservesCanonicalToolFileUris() {}

    @Test
    @DisplayName("settles projected URL files as canonical tool results")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void settlesProjectedUrlFilesAsCanonicalToolResults() {}

    @Test
    @DisplayName("derives typed output schemas and preserves dynamic output schemas")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void derivesTypedOutputSchemasAndPreservesDynamicOutputSchemas() {}

    @Test
    @DisplayName("preserves content tool results from dynamic tools")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void preservesContentToolResultsFromDynamicTools() {}

    @Test
    @DisplayName("does not mistake dynamic tool output fields for dispatcher state")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void doesNotMistakeDynamicToolOutputFieldsForDispatcherState() {}

    @Test
    @DisplayName("projects malformed tagged dynamic output as opaque JSON")
    @Disabled("needs: a Schema JSON Schema generator (tool output/input is an Effect Schema)")
    void projectsMalformedTaggedDynamicOutputAsOpaqueJson() {}

    @Test
    @DisplayName("executes tool calls for one step without looping by default")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void executesToolCallsForOneStepWithoutLoopingByDefault() {}

    @Test
    @DisplayName("passes tool call context to execute")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void passesToolCallContextToExecute() {}

    @Test
    @DisplayName("can expose tool schemas without executing tool calls")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void canExposeToolSchemasWithoutExecutingToolCalls() {}

    @Test
    @DisplayName("preserves provider metadata when folding streamed assistant content into follow-up history")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void preservesProviderMetadataWhenFoldingStreamedAssistantContentIntoFollowUpHistory() {}

    @Test
    @DisplayName("replays encrypted OpenAI reasoning items with tool outputs")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void replaysEncryptedOpenaiReasoningItemsWithToolOutputs() {}

    @Test
    @DisplayName("emits an error tool-result for unknown tools so the model can self-correct")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void emitsAnErrorToolResultForUnknownToolsSoTheModelCanSelfCorrect() {}

    @Test
    @DisplayName("emits an error tool-result when the LLM input fails the parameters schema")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void emitsAnErrorToolResultWhenTheLlmInputFailsTheParametersSchema() {}

    @Test
    @DisplayName("emits one error tool-result when the handler returns a ToolFailure")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void emitsOneErrorToolResultWhenTheHandlerReturnsAToolfailure() {}

    @Test
    @DisplayName("stops when the model finishes without requesting more tools")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void stopsWhenTheModelFinishesWithoutRequestingMoreTools() {}

    @Test
    @DisplayName("respects maxSteps and stops the loop")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void respectsMaxstepsAndStopsTheLoop() {}

    @Test
    @DisplayName("does not dispatch provider-executed tool calls")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void doesNotDispatchProviderExecutedToolCalls() {}

    @Test
    @DisplayName("dispatches multiple tool calls in one step concurrently")
    @Disabled("needs: packages/ai/src/protocols (openai-chat/anthropic-messages/openai-responses), test/lib/tool-runtime.ts, test/lib/http.ts")
    void dispatchesMultipleToolCallsInOneStepConcurrently() {}
}
