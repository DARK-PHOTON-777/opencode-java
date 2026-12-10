package opencode.ai.protocols.utils;

// Port of ai/test/tool-stream.test.ts (describe "ToolStream"). Test cases mirror upstream one-for-one.

import static effect4j.test.Expect.*;

import effect4j.Eff;
import effect4j.Exit;
import effect4j.test.T;
import java.util.List;
import java.util.Map;
import opencode.ai.protocols.utils.ToolStream.AppendOutcome;
import opencode.ai.protocols.utils.ToolStream.Delta;
import opencode.ai.protocols.utils.ToolStream.FinishResult;
import opencode.ai.protocols.utils.ToolStream.PendingTool;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.StreamEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ToolStream")
class ToolStreamTest {
    private static final String ADAPTER = "test-route";

    private static StreamEvent start(String id, String name) {
        return StreamEvent.toolInputStart(id, name, null, null, null);
    }

    private static StreamEvent delta(String id, String name, String text, Object input) {
        return StreamEvent.toolInputDelta(id, name, null, text, input);
    }

    private static StreamEvent end(String id, String name) {
        return StreamEvent.toolInputEnd(id, name, null, null);
    }

    private static StreamEvent call(String id, String name, Object input, Boolean providerExecuted) {
        return StreamEvent.toolCall(id, name, null, input, providerExecuted, null);
    }

    private static StreamEvent error(String id, String name, String raw) {
        return StreamEvent.toolInputError(id, name, null, raw);
    }

    private static PendingTool tool(String id, String name, String input) {
        return new PendingTool(id, name, null, input, null, null);
    }

    private static PendingTool providerTool(String id, String name, String input) {
        return new PendingTool(id, name, null, input, true, null);
    }

    /** `if (ToolStream.isError(result)) return yield* result`: a typed failure is thrown into the direct-style body. */
    @SuppressWarnings("unchecked")
    private static <K> AppendOutcome<K> ok(Object result) {
        if (result instanceof AIError e) throw new Eff.Failed(e);
        return (AppendOutcome<K>) result;
    }

    @Test
    @DisplayName("starts from OpenAI-style deltas and finalizes parsed input")
    void startsFromOpenAiStyleDeltasAndFinalizesParsedInput() {
        T.effect(() -> {
            AppendOutcome<Integer> first = ok(ToolStream.appendOrStart(ADAPTER, ToolStream.<Integer>empty(), 0,
                    new Delta("call_1", "lookup", "{\"query\"", null), "missing tool"));
            AppendOutcome<Integer> second = ok(ToolStream.appendOrStart(ADAPTER, first.tools(), 0,
                    new Delta(null, null, ":\"weather\"}", null), "missing tool"));
            var finished = Eff.await(ToolStream.finish(ADAPTER, second.tools(), 0));

            expect(first.events()).toEqual(List.of(
                    start("call_1", "lookup"),
                    delta("call_1", "lookup", "{\"query\"", Map.of())));
            expect(second.events()).toEqual(List.of(
                    delta("call_1", "lookup", ":\"weather\"}", Map.of("query", "weather"))));
            expect(finished).toEqual(new FinishResult<>(Map.of(), List.of(
                    end("call_1", "lookup"),
                    call("call_1", "lookup", Map.of("query", "weather"), null))));
            return null;
        });
    }

    @Test
    @DisplayName("exposes cumulative partial string values")
    void exposesCumulativePartialStringValues() {
        AppendOutcome<Integer> result = ok(ToolStream.appendOrStart(ADAPTER, ToolStream.<Integer>empty(), 0,
                new Delta("call_1", "lookup", "{\"query\":\"wea", null), "missing tool"));

        expect(result.events().get(result.events().size() - 1)).toEqual(
                delta("call_1", "lookup", "{\"query\":\"wea", Map.of("query", "wea")));
    }

    @Test
    @DisplayName("defaults partial input to an empty object when the accumulated value cannot be parsed")
    void defaultsPartialInputToAnEmptyObjectWhenTheAccumulatedValueCannotBeParsed() {
        AppendOutcome<Integer> result = ok(ToolStream.appendOrStart(ADAPTER, ToolStream.<Integer>empty(), 0,
                new Delta("call_1", "lookup", "x", null), "missing tool"));

        expect(result.events()).toEqual(List.of(
                start("call_1", "lookup"),
                delta("call_1", "lookup", "x", Map.of())));
    }

    @Test
    @DisplayName("keeps accumulated identity when later deltas contain empty strings")
    void keepsAccumulatedIdentityWhenLaterDeltasContainEmptyStrings() {
        T.effect(() -> {
            AppendOutcome<Integer> first = ok(ToolStream.appendOrStart(ADAPTER, ToolStream.<Integer>empty(), 0,
                    new Delta("call_1", "lookup", "{\"query\"", null), "missing tool"));
            AppendOutcome<Integer> second = ok(ToolStream.appendOrStart(ADAPTER, first.tools(), 0,
                    new Delta("", "", ":\"weather\"}", null), "missing tool"));
            var finished = Eff.await(ToolStream.finish(ADAPTER, second.tools(), 0));

            expect(finished.events()).toEqual(List.of(
                    end("call_1", "lookup"),
                    call("call_1", "lookup", Map.of("query", "weather"), null)));
            return null;
        });
    }

    @Test
    @DisplayName("fails appendExisting when the provider skipped the tool start")
    void failsAppendExistingWhenTheProviderSkippedTheToolStart() {
        Object error = ToolStream.appendExisting(ADAPTER, ToolStream.<Integer>empty(), 0, "{}", "missing tool");

        expect(error).toBeInstanceOf(AIError.class);
        if (ToolStream.isError(error)) expect(((AIError) error).getMessage()).toBe("missing tool");
    }

    @Test
    @DisplayName("uses final input override without losing accumulated deltas")
    void usesFinalInputOverrideWithoutLosingAccumulatedDeltas() {
        T.effect(() -> {
            var tools = ToolStream.start(ToolStream.<String>empty(), "item_1",
                    tool("call_1", "lookup", "{\"query\":\"partial\"}"));
            var finished = Eff.await(ToolStream.finish(ADAPTER, tools, "item_1", "{\"query\":\"final\"}"));

            expect(finished).toEqual(new FinishResult<>(Map.of(), List.of(
                    end("call_1", "lookup"),
                    call("call_1", "lookup", Map.of("query", "final"), null))));
            return null;
        });
    }

    @Test
    @DisplayName("rejects incomplete final local input")
    void rejectsIncompleteFinalLocalInput() {
        T.effect(() -> {
            var tools = ToolStream.start(ToolStream.<String>empty(), "item_1",
                    tool("call_1", "lookup", "{\"query\":\"partial"));
            var finished = Eff.await(ToolStream.finish(ADAPTER, tools, "item_1"));

            expect(finished).toEqual(new FinishResult<>(Map.of(), List.of(
                    end("call_1", "lookup"),
                    error("call_1", "lookup", "{\"query\":\"partial"))));
            return null;
        });
    }

    @Test
    @DisplayName("rejects malformed string escapes in final local input")
    void rejectsMalformedStringEscapesInFinalLocalInput() {
        T.effect(() -> {
            String raw = "{\"path\":\"A\\H\",\"text\":\"first\tsecond\"}";
            var tools = ToolStream.start(ToolStream.<String>empty(), "item_1", tool("call_1", "lookup", raw));
            var finished = Eff.await(ToolStream.finish(ADAPTER, tools, "item_1"));

            expect(finished.events()).toEqual(List.of(
                    end("call_1", "lookup"),
                    error("call_1", "lookup", raw)));
            return null;
        });
    }

    @Test
    @DisplayName("rejects invalid final local input instead of defaulting to an empty object")
    void rejectsInvalidFinalLocalInputInsteadOfDefaultingToAnEmptyObject() {
        T.effect(() -> {
            var tools = ToolStream.start(ToolStream.<String>empty(), "item_1", tool("call_1", "lookup", "invalid"));
            var finished = Eff.await(ToolStream.finish(ADAPTER, tools, "item_1"));

            expect(finished.events()).toEqual(List.of(
                    end("call_1", "lookup"),
                    error("call_1", "lookup", "invalid")));
            return null;
        });
    }

    @Test
    @DisplayName("rejects incomplete input without dropping valid parallel tool calls")
    void rejectsIncompleteInputWithoutDroppingValidParallelToolCalls() {
        T.effect(() -> {
            var valid = ToolStream.start(ToolStream.<Integer>empty(), 0,
                    tool("call_valid", "lookup", "{\"query\":\"weather\"}"));
            var tools = ToolStream.start(valid, 1, tool("call_invalid", "lookup", "{\"query\":\"partial"));
            var finished = Eff.await(ToolStream.finishAll(ADAPTER, tools));

            expect(finished).toEqual(new FinishResult<>(Map.of(), List.of(
                    end("call_valid", "lookup"),
                    call("call_valid", "lookup", Map.of("query", "weather"), null),
                    end("call_invalid", "lookup"),
                    error("call_invalid", "lookup", "{\"query\":\"partial"))));
            return null;
        });
    }

    @Test
    @DisplayName("keeps malformed provider-executed input terminal")
    void keepsMalformedProviderExecutedInputTerminal() {
        T.effect(() -> {
            var tools = ToolStream.start(ToolStream.<String>empty(), "item_1",
                    providerTool("call_1", "web_search", "{\"query\":\"partial"));
            Exit<?, ?> result = T.exit(ToolStream.finish(ADAPTER, tools, "item_1"));

            expect(result).toBeInstanceOf(Exit.Failure.class);
            return null;
        });
    }

    @Test
    @DisplayName("preserves providerExecuted and clears all tools")
    void preservesProviderExecutedAndClearsAllTools() {
        T.effect(() -> {
            var first = ToolStream.start(ToolStream.<Integer>empty(), 0, tool("call_1", "lookup", "{}"));
            var tools = ToolStream.start(first, 1, providerTool("call_2", "web_search", "{\"query\":\"docs\"}"));
            var finished = Eff.await(ToolStream.finishAll(ADAPTER, tools));

            expect(finished).toEqual(new FinishResult<>(Map.of(), List.of(
                    end("call_1", "lookup"),
                    call("call_1", "lookup", Map.of(), null),
                    end("call_2", "web_search"),
                    call("call_2", "web_search", Map.of("query", "docs"), true))));
            return null;
        });
    }
}
