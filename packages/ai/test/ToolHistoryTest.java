package opencode.ai;

import static effect4j.test.Expect.*;

import java.util.List;
import java.util.Map;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolCallPartInput;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Upstream {@code ai/test/tool-history.test.ts}. */
class ToolHistoryTest {

    static ToolCallPart toolCall(String id) {
        return toolCall(id, id);
    }

    static ToolCallPart toolCall(String id, String name) {
        return ToolCallPart.make(new ToolCallPartInput(id, name, null, Map.of(), null, null, null, null));
    }

    static Message toolResult(String id, Object value, String name, String resultType) {
        return Message.tool(ToolResultPart.make(new ToolResultPartInput(id, name, null, value, resultType, null, null, null, null)));
    }

    static Message toolResult(String id, Object value) {
        return toolResult(id, value, id, null);
    }

    @Nested
    @DisplayName("tool history normalization")
    class ToolHistoryNormalization {

        @Test
        @DisplayName("fills missing local results before the next step")
        void fillsMissingLocalResultsBeforeTheNextStep() {
            List<Message> normalized = ToolHistory.normalizeToolHistory(List.of(
                    Message.assistant(List.of(toolCall("first"), toolCall("second"))),
                    toolResult("first", "done", "wrong", "text"),
                    Message.user("Continue."),
                    Message.assistant(toolCall("trailing"))));

            expect(normalized.stream().map(Message::role).toList()).toEqual(
                    List.of("assistant", "tool", "tool", "user", "assistant", "tool"));
            expect(normalized.get(1).content().get(0)).toMatchObject(
                    Map.of("type", "tool-result", "id", "first", "name", "first"));
            expect(normalized.get(2).content()).toEqual(List.of(Map.of(
                    "type", "tool-result", "id", "second", "name", "second",
                    "result", Map.of("type", "error", "value", "Tool result missing"))));
            expect(normalized.get(4).content()).toEqual(List.of(toolCall("trailing")));
            expect(normalized.get(5).content()).toEqual(List.of(Map.of(
                    "type", "tool-result", "id", "trailing", "name", "trailing",
                    "result", Map.of("type", "error", "value", "Tool result missing"))));
        }

        @Test
        @DisplayName("fills missing results for trailing calls without replacing available results")
        void fillsMissingResultsForTrailingCallsWithoutReplacingAvailableResults() {
            Message calls = Message.assistant(List.of(toolCall("answered"), toolCall("unanswered")));
            Message answered = toolResult("answered", "done", "answered", "text");
            ToolCallPart hosted = ToolCallPart.make(new ToolCallPartInput("hosted", "web_search", null, Map.of(), true, null, null, null));

            expect(ToolHistory.normalizeToolHistory(List.of(calls, answered))).toEqual(List.of(
                    calls,
                    answered,
                    Message.tool(ToolResultPart.make(new ToolResultPartInput("unanswered", "unanswered", null,
                            "Tool result missing", "error", null, null, null, null)))));
            expect(ToolHistory.normalizeToolHistory(List.of(Message.assistant(hosted))))
                    .toEqual(List.of(Message.assistant(hosted)));
        }

        @Test
        @DisplayName("normalizes empty results without changing whitespace or media")
        void normalizesEmptyResultsWithoutChangingWhitespaceOrMedia() {
            Map<String, Object> media = Map.of("type", "file", "uri", "data:image/png;base64,AQID", "mime", "image/png");
            List<Message> normalized = ToolHistory.normalizeToolHistory(List.of(
                    Message.assistant(List.of(toolCall("text"), toolCall("content"), toolCall("error"),
                            toolCall("mixed"), toolCall("whitespace"))),
                    toolResult("text", "", "text", "text"),
                    toolResult("content", List.of(), "content", "content"),
                    toolResult("error", "", "error", "error"),
                    toolResult("mixed", List.of(Map.of("type", "text", "text", ""), media), "mixed", "content"),
                    toolResult("whitespace", "   ", "whitespace", "text")));

            expect(normalized.subList(1, normalized.size()).stream().map(m -> m.content().get(0)).toList()).toEqual(List.of(
                    Map.of("type", "tool-result", "id", "text", "name", "text",
                            "result", Map.of("type", "text", "value", "(no tool output)")),
                    Map.of("type", "tool-result", "id", "content", "name", "content",
                            "result", Map.of("type", "text", "value", "(no tool output)")),
                    Map.of("type", "tool-result", "id", "error", "name", "error",
                            "result", Map.of("type", "error", "value", "(no tool output)")),
                    Map.of("type", "tool-result", "id", "mixed", "name", "mixed",
                            "result", Map.of("type", "content", "value", List.of(media))),
                    Map.of("type", "tool-result", "id", "whitespace", "name", "whitespace",
                            "result", Map.of("type", "text", "value", "   "))));
        }

        @Test
        @DisplayName("leaves unmatched and provider-executed history unchanged")
        void leavesUnmatchedAndProviderExecutedHistoryUnchanged() {
            ToolCallPart hostedCall = ToolCallPart.make(new ToolCallPartInput("hosted", "web_search", null, Map.of(), true, null, null, null));
            ToolResultPart hostedResult = ToolResultPart.make(new ToolResultPartInput("hosted", "web_search", null, "",
                    "text", true, null, null, null));
            Message hosted = Message.assistant(List.of(hostedCall, hostedResult));
            Message orphan = toolResult("orphan", "ignored", "orphan", "text");

            expect(ToolHistory.normalizeToolHistory(List.of(orphan, hosted))).toEqual(List.of(orphan, hosted));
        }

        @Test
        @DisplayName("uses a matching call as the complete tool identity")
        void usesAMatchingCallAsTheCompleteToolIdentity() {
            List<Message> normalized = ToolHistory.normalizeToolHistory(List.of(
                    Message.assistant(ToolCallPart.make(new ToolCallPartInput("call_1", "lookup", null, Map.of(), null, null, null, null))),
                    Message.tool(ToolResultPart.make(new ToolResultPartInput("call_1", "wrong", "stale", "done", null, null, null, null, null)))));

            expect(normalized.get(1).content().get(0)).toMatchObject(Map.of("name", "lookup"));
        }

        @Test
        @DisplayName("moves system updates after the results of pending calls")
        void movesSystemUpdatesAfterTheResultsOfPendingCalls() {
            Message calls = Message.assistant(List.of(toolCall("first"), toolCall("second")));
            Message first = toolResult("first", "one", "first", "text");
            Message second = toolResult("second", "two", "second", "text");
            Message update = Message.system("First update.");
            Message later = Message.system("Second update.");
            Message user = Message.user("Continue.");

            expect(ToolHistory.normalizeToolHistory(List.of(calls, first, update, later, second, user))).toEqual(List.of(
                    calls, first, second, update, later, user));
            expect(ToolHistory.normalizeToolHistory(List.of(Message.assistant(toolCall("first")), update, user)))
                    .toEqual(List.of(Message.assistant(toolCall("first")), missing("first"), update, user));
            expect(ToolHistory.normalizeToolHistory(List.of(Message.assistant(toolCall("first")), update)))
                    .toEqual(List.of(Message.assistant(toolCall("first")), missing("first"), update));
        }

        private Message missing(String id) {
            return Message.tool(ToolResultPart.make(new ToolResultPartInput(id, id, null, "Tool result missing", "error",
                    null, null, null, null)));
        }

        @Test
        @DisplayName("moves effort updates after the results of pending calls")
        void movesEffortUpdatesAfterTheResultsOfPendingCalls() {
            Message call = Message.assistant(toolCall("first"));
            Message result = toolResult("first", "one", "first", "text");
            Message effort = Message.effort("low", "high");

            expect(ToolHistory.normalizeToolHistory(List.of(call, effort, result))).toEqual(List.of(call, result, effort));
        }

        @Test
        @DisplayName("keeps system updates in place when no call is pending")
        void keepsSystemUpdatesInPlaceWhenNoCallIsPending() {
            List<Message> history = List.of(Message.assistant(toolCall("first")), toolResult("first", "one", "first", "text"));
            Message update = Message.system("Update.");
            List<Message> input = new java.util.ArrayList<>();
            input.add(Message.user("Start."));
            input.add(update);
            input.addAll(history);
            input.add(update);
            input.add(Message.user("Continue."));

            expect(ToolHistory.normalizeToolHistory(input)).toBe(input);
        }
    }
}
