package opencode.ai.schema;

import static effect4j.test.Expect.expect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.ResponseFold;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Upstream {@code ai/test/response.test.ts} (describe {@code "LLMResponse reducer"}). */
class ResponseTest {
    private static final Map<String, Map<String, Object>> NATIVE = Map.of("anthropic", Map.of("signature", "sig"));

    static ResponseFold.State reduce(List<StreamEvent> events) {
        ResponseFold.State state = ResponseFold.empty();
        for (StreamEvent event : events) state = ResponseFold.reduce(state, event);
        return state;
    }

    static List<StreamEvent> finishEvents(List<StreamEvent> events) {
        return events.stream().filter(e -> "finish".equals(e.type())).toList();
    }

    /** {@code { outputTokens: n }} */
    static Usage outUsage(double n) {
        return new Usage(null, null, n, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** {@code { inputTokens: n }} */
    static Usage inUsage(double n) {
        return new Usage(null, n, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    static FinishDetails stop() {
        return new FinishDetails("stop", null, null);
    }

    static List<StreamEvent> concat(List<StreamEvent> a, StreamEvent... b) {
        List<StreamEvent> out = new ArrayList<>(a);
        out.addAll(List.of(b));
        return out;
    }

    @Nested
    @DisplayName("LLMResponse reducer")
    class LLMResponseReducer {

        @Test
        @DisplayName("assembles interleaved reasoning and text with end metadata")
        void assemblesInterleavedReasoningAndTextWithEndMetadata() {
            List<StreamEvent> events = List.of(
                    StreamEvent.reasoningStart("r1", null),
                    StreamEvent.reasoningDelta("r1", "I should ", null),
                    StreamEvent.textStart("t1", null),
                    StreamEvent.reasoningDelta("r1", "compare...", null),
                    StreamEvent.reasoningEnd("r1", null, NATIVE),
                    StreamEvent.textDelta("t1", "Answer", null),
                    StreamEvent.textEnd("t1", null, null),
                    StreamEvent.finish(stop(), outUsage(5), null, null));
            LLMResponse response = LLMResponse.fromEvents(events);

            expect(response.finish()).toEqual(stop());
            expect(response.usage().outputTokens()).toBe(5.0);
            expect(response.events()).toEqual(events);
            expect(response.events().stream().map(StreamEvent::type).toList()).toEqual(List.of(
                    "reasoning-start",
                    "reasoning-delta",
                    "text-start",
                    "reasoning-delta",
                    "reasoning-end",
                    "text-delta",
                    "text-end",
                    "finish"));
            expect(finishEvents(response.events())).toHaveLength(1);
            expect(response.message().content()).toEqual(List.of(
                    new ReasoningPart("reasoning", "I should compare...", null, null, NATIVE),
                    new TextPart("text", "Answer", null, null)));
        }

        @Test
        @DisplayName("preserves partial content without completing a failed stream")
        void preservesPartialContentWithoutCompletingAFailedStream() {
            ResponseFold.State state = reduce(List.of(
                    StreamEvent.textStart("t1", null), StreamEvent.textDelta("t1", "partial", null)));

            expect(ResponseFold.complete(state)).toBeUndefined();
            expect(state.message.content()).toEqual(List.of(new TextPart("text", "partial", null, null)));
        }

        @Test
        @DisplayName("does not complete ended content without a terminal finish")
        void doesNotCompleteEndedContentWithoutATerminalFinish() {
            ResponseFold.State state = reduce(List.of(
                    StreamEvent.textStart("t1", null),
                    StreamEvent.textDelta("t1", "partial", null),
                    StreamEvent.textEnd("t1", null, null)));

            expect(ResponseFold.complete(state)).toBeUndefined();
            expect(state.message.content()).toEqual(List.of(new TextPart("text", "partial", null, null)));
        }

        @Test
        @DisplayName("assembles a long text stream")
        void assemblesALongTextStream() {
            List<StreamEvent> events = new ArrayList<>();
            events.add(StreamEvent.textStart("t1", null));
            for (int index = 0; index < 50_000; index++) {
                events.add(StreamEvent.textDelta("t1", Integer.toString(index % 10), null));
            }
            events.add(StreamEvent.finish(new FinishDetails("stop", null, null), null, null, null));
            LLMResponse response = LLMResponse.fromEvents(events);

            expect(response.events()).toHaveLength(50_002);
            expect(response.text()).toBe("0123456789".repeat(5_000));
        }

        @Test
        @Disabled("needs: lazy ToolInputDelta.input getter (Java records are eager, so the read count cannot be observed)")
        @DisplayName("completes a step without reading the partial input of its tool-input deltas")
        void completesAStepWithoutReadingThePartialInputOfItsToolInputDeltas() {
            StreamEvent delta = StreamEvent.toolInputDelta("call-1", "write", null, "{\"path\":", Map.of());
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.toolInputStart("call-1", "write", null, null, null),
                    delta,
                    StreamEvent.toolCall("call-1", "write", null, Map.of("path", "a.txt"), null, null),
                    StreamEvent.finish(new FinishDetails("tool-calls", null, null), null, null, null)));

            expect(response.events().get(1)).toBe(delta);
        }

        @Test
        @DisplayName("keeps completed responses independent of later folding")
        void keepsCompletedResponsesIndependentOfLaterFolding() {
            ResponseFold.State state = reduce(List.of(
                    StreamEvent.textStart("t1", null),
                    StreamEvent.textDelta("t1", "a", null),
                    StreamEvent.finish(new FinishDetails("stop", null, null), null, null, null)));
            LLMResponse response = ResponseFold.complete(state);
            TextResponse partial = ResponseFold.partial(state);
            ResponseFold.reduce(state, StreamEvent.textDelta("t1", "b", null));

            expect(response.events()).toHaveLength(3);
            expect(partial.message().content()).toEqual(List.of(new TextPart("text", "a", null, null)));
            expect(ResponseFold.empty().events).not.toBe(ResponseFold.empty().events);
        }

        @Test
        @DisplayName("uses terminal usage when present and keeps prior usage when finish omits it")
        void usesTerminalUsageWhenPresentAndKeepsPriorUsageWhenFinishOmitsIt() {
            LLMResponse withFinishUsage = LLMResponse.fromEvents(List.of(
                    StreamEvent.stepFinish(0, stop(), inUsage(3), null),
                    StreamEvent.finish(stop(), outUsage(2), null, null)));
            LLMResponse withoutFinishUsage = LLMResponse.fromEvents(List.of(
                    StreamEvent.stepFinish(0, stop(), inUsage(3), null),
                    StreamEvent.finish(stop(), null, null, null)));

            expect(withFinishUsage.usage().outputTokens()).toBe(2.0);
            expect(withoutFinishUsage.usage().inputTokens()).toBe(3.0);
        }

        @Test
        @DisplayName("preserves the raw finish reason")
        void preservesTheRawFinishReason() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.finish(new FinishDetails("unknown", null, "provider_limit"), null, null, null)));

            expect(response.finish()).toEqual(new FinishDetails("unknown", null, "provider_limit"));
        }

        @Test
        @DisplayName("assembles tool-call content only after the completed tool call event")
        void assemblesToolCallContentOnlyAfterTheCompletedToolCallEvent() {
            ResponseFold.State pending = reduce(List.of(
                    StreamEvent.toolInputStart("call_1", "lookup", null, null, null),
                    StreamEvent.toolInputDelta("call_1", "lookup", null, "{\"query\"", null)));

            expect(pending.message.content()).toEqual(List.of());
            expect(pending.toolInputs.get("call_1").text()).toBe("{\"query\"");

            LLMResponse response = LLMResponse.fromEvents(concat(pending.events,
                    StreamEvent.toolInputDelta("call_1", "lookup", null, ":\"weather\"}", null),
                    StreamEvent.toolInputEnd("call_1", "lookup", null, null),
                    StreamEvent.toolCall("call_1", "lookup", null, Map.of("query", "weather"), null, null),
                    StreamEvent.finish(new FinishDetails("tool-calls", null, null), null, null, null)));

            expect(response.message().content()).toEqual(List.of(
                    new ToolCallPart("tool-call", "call_1", "lookup", null, Map.of("query", "weather"), null, null, null)));
        }

        @Test
        @DisplayName("authoritative text-end value replaces accumulated deltas")
        void authoritativeTextEndValueReplacesAccumulatedDeltas() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.textStart("t1", null),
                    StreamEvent.textDelta("t1", "Hel", null),
                    StreamEvent.textEnd("t1", "Hello!", null),
                    StreamEvent.finish(stop(), null, null, null)));

            expect(response.message().content()).toEqual(List.of(new TextPart("text", "Hello!", null, null)));
            expect(response.text()).toBe("Hello!");
        }

        @Test
        @DisplayName("text-end without value keeps joined deltas")
        void textEndWithoutValueKeepsJoinedDeltas() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.textStart("t1", null),
                    StreamEvent.textDelta("t1", "Hel", null),
                    StreamEvent.textDelta("t1", "lo", null),
                    StreamEvent.textEnd("t1", null, null),
                    StreamEvent.finish(stop(), null, null, null)));

            expect(response.message().content()).toEqual(List.of(new TextPart("text", "Hello", null, null)));
            expect(response.text()).toBe("Hello");
        }

        @Test
        @DisplayName("authoritative reasoning-end value replaces only its own fragment")
        void authoritativeReasoningEndValueReplacesOnlyItsOwnFragment() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.reasoningStart("r1:0", null),
                    StreamEvent.reasoningDelta("r1:0", "First summ", null),
                    StreamEvent.reasoningEnd("r1:0", "First summary.", null),
                    StreamEvent.reasoningStart("r1:1", null),
                    StreamEvent.reasoningDelta("r1:1", "Second summary.", null),
                    StreamEvent.reasoningEnd("r1:1", null, null),
                    StreamEvent.finish(stop(), null, null, null)));

            expect(response.message().content()).toEqual(List.of(
                    new ReasoningPart("reasoning", "First summary.", null, null, null),
                    new ReasoningPart("reasoning", "Second summary.", null, null, null)));
            expect(response.reasoning()).toBe("First summary.Second summary.");
        }

        @Test
        @DisplayName("end value recovers a fragment that streamed no deltas")
        void endValueRecoversAFragmentThatStreamedNoDeltas() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.textStart("t1", null),
                    StreamEvent.textEnd("t1", "Hello!", null),
                    StreamEvent.finish(stop(), null, null, null)));

            expect(response.message().content()).toEqual(List.of(new TextPart("text", "Hello!", null, null)));
            expect(response.text()).toBe("Hello!");
        }

        @Test
        @DisplayName("message helpers read the same text, reasoning and tool calls as the events")
        void messageHelpersReadTheSameTextReasoningAndToolCallsAsTheEvents() {
            LLMResponse response = LLMResponse.fromEvents(List.of(
                    StreamEvent.reasoningDelta("r1", "Think", null),
                    StreamEvent.reasoningEnd("r1", "Thought.", null),
                    StreamEvent.textDelta("t1", "Hel", null),
                    StreamEvent.textEnd("t1", "Hello", null),
                    StreamEvent.textEnd("t2", " there", null),
                    StreamEvent.toolCall("call_1", "lookup", null, Map.of("query", "weather"), null, null),
                    StreamEvent.toolCall("call_2", "web_search", null, Map.of(), true, null),
                    StreamEvent.textDelta("t1", "!", null),
                    StreamEvent.finish(new FinishDetails("tool-calls", null, null), null, null, null)));
            if (response == null) throw new IllegalStateException("expected a completed response");

            expect(Message.text(response.message())).toBe("Hello! there");
            expect(Message.text(response.message())).toBe(response.text());
            expect(Message.reasoning(response.message())).toBe(response.reasoning());
            // TS compares Message.toolCalls (parts) with response.toolCalls (events) by value; the Java types differ,
            // so the ids of both lists are compared instead.
            expect(Message.toolCalls(response.message()).stream().map(ToolCallPart::id).toList())
                    .toEqual(response.toolCalls().stream().map(e -> ((ToolCall) e).id()).toList());
        }

        @Test
        @DisplayName("Message.text reads any message role")
        void messageTextReadsAnyMessageRole() {
            List<Message> messages = List.of(Message.user("Hi"), Message.system("Be brief"), Message.assistant("Hello"));

            expect(messages.stream().map(Message::text).toList()).toEqual(List.of("Hi", "Be brief", "Hello"));
        }

        @Test
        @DisplayName("clears malformed tool input without appending an executable call")
        void clearsMalformedToolInputWithoutAppendingAnExecutableCall() {
            ResponseFold.State state = reduce(List.of(
                    StreamEvent.toolInputStart("call_1", "lookup", null, null, null),
                    StreamEvent.toolInputDelta("call_1", "lookup", null, "{\"query\":\"partial", null),
                    StreamEvent.toolInputError("call_1", "lookup", null, "{\"query\":\"partial")));

            expect(state.toolInputs).toEqual(Map.of());
            expect(state.message.content()).toEqual(List.of());
        }
    }
}
