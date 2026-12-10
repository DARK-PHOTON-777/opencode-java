package opencode.ai;

import static effect4j.test.Expect.expect;

import java.util.List;
import java.util.Map;
import opencode.ai.Loop;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.ToolRuntime.PendingCall;
import opencode.ai.schema.Events.Experimental;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.AudioMeter;
import opencode.ai.schema.Events.AudioUsage;
import opencode.ai.schema.Events.ImageMeter;
import opencode.ai.schema.Events.ImageUsage;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Events.VideoMeter;
import opencode.ai.schema.Events.VideoUsage;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;
import opencode.ai.schema.Tools.ToolResultValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Upstream {@code ai/test/loop-steps.test.ts}: the step helpers of {@code opencode.ai.Loop}. */
class LoopStepsTest {
    // Upstream: LanguageModel.make({ id, provider, api: OpenAIChat.api }). The OpenAIChat protocol is not compiled yet,
    // so the api is left unset; no assertion here reads it.
    static final Model model = new Model("language", "fictional-model", "fixture", null, Map.of());

    static LLMResponse step(StreamEvent... events) {
        return responseOf(events, "tool-calls");
    }

    static LLMResponse cutOff(StreamEvent... events) {
        return responseOf(events, "length");
    }

    static LLMResponse responseOf(StreamEvent[] events, String reason) {
        List<StreamEvent> all = new java.util.ArrayList<>(List.of(events));
        all.add(StreamEvent.finish(new FinishDetails(reason, null, null), null, null, null));
        return LLMResponse.fromEvents(all);
    }

    static final StreamEvent read = StreamEvent.toolCall("call-1", "read_file", null, Map.of("path", "a.txt"), null, null);
    static final StreamEvent hosted = StreamEvent.toolCall("call-2", "web_search", null, Map.of(), true, null);
    static final StreamEvent invalid = StreamEvent.toolInputError("call-4", "read_file", null, "{\"path\": \"a");
    static final StreamEvent answer = StreamEvent.toolCall("call-3", "generate_object", null, Map.of("text", "hi"), null, null);

    static LLMRequest request(Object toolChoice) {
        return Text.request(new Text.LLMRequestInput(model, null, null, toolChoice, null, null, null,
                "Read the file.", null, null, null, null, null, null));
    }

    static Usage usage(Double contextTokens, Double inputTokens, Double outputTokens, Double webSearches,
            ImageUsage image, AudioUsage audio, VideoUsage video, Experimental experimental) {
        return new Usage(contextTokens, inputTokens, outputTokens, null, null, null, null, null, webSearches, image,
                audio, video, experimental, null, null);
    }

    static DispatchResult ok(String type, String value) {
        return new DispatchResult(new ToolResultValue(type, value), null, List.of());
    }

    @Nested
    @DisplayName("pendingCalls")
    class PendingCalls {
        @Test
        @DisplayName("returns client calls and skips provider-executed ones")
        void returnsClientCallsAndSkipsProviderExecutedOnes() {
            expect(Loop.pendingCalls(step(read, hosted), null).stream().map(item -> item.call().id()).toList())
                    .toEqual(List.of("call-1"));
        }

        @Test
        @DisplayName("answers input that is not valid JSON with an error and an empty replayed call")
        void answersInvalidJsonWithErrorAndEmptyReplayedCall() {
            List<PendingCall> calls = Loop.pendingCalls(step(invalid), null);
            expect(calls.size()).toBe(1);
            ToolCallPart call = calls.get(0).call();
            expect(call.type()).toBe("tool-call");
            expect(call.id()).toBe("call-4");
            expect(call.name()).toBe("read_file");
            expect(call.input()).toEqual(Map.of());
            expect(calls.get(0).error())
                    .toBe("Invalid tool arguments: the input is not valid JSON. Received: {\"path\": \"a");
            expect(calls.get(0).result()).toBeNull();
        }

        @Test
        @DisplayName("returns nothing when the step hit the output token limit")
        void returnsNothingWhenStepHitOutputLimit() {
            expect(Loop.pendingCalls(cutOff(read, invalid), null)).toEqual(List.of());
        }

        @Test
        @DisplayName("returns nothing when the answer tool is the step's only client call")
        void returnsNothingWhenAnswerToolIsOnlyCall() {
            expect(Loop.pendingCalls(step(answer), "generate_object")).toEqual(List.of());
            expect(Loop.pendingCalls(step(hosted, answer), "generate_object")).toEqual(List.of());
            expect(Loop.pendingCalls(step(answer), null).stream().map(item -> item.call().id()).toList())
                    .toEqual(List.of("call-3"));
        }
    }

    @Nested
    @DisplayName("nextRequest")
    class NextRequest {
        @Test
        @DisplayName("appends the assistant message and one tool message per call")
        void appendsAssistantMessageAndOneToolMessagePerCall() {
            LLMRequest request = request(null);
            LLMResponse response = step(read);
            List<DispatchResult> results = List.of(ok("text", "hello"));
            LLMRequest next = Loop.nextRequest(request, response, List.of(new PendingCall(callOf(read))), results, false);

            expect(next.messages().stream().map(Message::role).toList()).toEqual(List.of("user", "assistant", "tool"));
            expect(next.messages().get(1)).toBe(response.message());
            expect(next.messages().get(2)).toEqual(Message.tool(new ToolResultPartInput("call-1", "read_file", null,
                    new ToolResultValue("text", "hello"), null, null, null, null, null)));
        }

        @Test
        @DisplayName("resets a forced toolChoice unless it is kept, and adds the replayed call for invalid input")
        void resetsForcedToolChoiceUnlessKept() {
            LLMRequest request = request("required");
            LLMResponse response = step(invalid);
            List<PendingCall> calls = Loop.pendingCalls(response, null);
            List<DispatchResult> results = List.of(new DispatchResult(new ToolResultValue("error", "bad"), null, List.of()));

            expect(Loop.nextRequest(request, response, calls, results, false).toolChoice().type()).toBe("auto");
            expect(Loop.nextRequest(request, response, calls, results, true).toolChoice().type()).toBe("required");
            List<ContentPart> content = ((AssistantMessage) Loop.nextRequest(request, response, calls, results, false)
                    .messages().get(1)).content();
            expect(content).toEqual(List.of(calls.get(0).call()));
        }

        @Test
        @DisplayName("does not replay an answer call the assistant message already holds")
        void doesNotReplayAnswerCallAlreadyInAssistantMessage() {
            LLMRequest request = request(null);
            LLMResponse response = step(read, answer);
            List<PendingCall> calls = Loop.pendingCalls(response, "generate_object");
            List<DispatchResult> results = calls.stream().map(c -> ok("text", "ok")).toList();
            LLMRequest next = Loop.nextRequest(request, response, calls, results, true);

            expect(next.messages().get(1)).toBe(response.message());
            List<ContentPart> rest = next.messages().subList(2, next.messages().size()).stream()
                    .map(message -> (ContentPart) message.content().get(0)).toList();
            expect(rest.size()).toBe(2);
            expect(((ToolResultPart) rest.get(0)).id()).toBe("call-1");
            expect(((ToolResultPart) rest.get(1)).id()).toBe("call-3");
        }
    }

    @Nested
    @DisplayName("addUsage")
    class AddUsage {
        @Test
        @DisplayName("sums counts and keeps the latest context size")
        void sumsCountsAndKeepsLatestContextSize() {
            Usage total = Loop.addUsage(usage(12.0, 10.0, 2.0, null, null, null, null, null),
                    usage(34.0, 20.0, null, null, null, null, null, null));
            expect(total).toEqual(usage(34.0, 30.0, 2.0, null, null, null, null, null));
        }

        @Test
        @DisplayName("sums media meters, web searches and experimental units key by key")
        void sumsMediaMetersWebSearchesAndExperimentalUnits() {
            Usage total = Loop.addUsage(
                    usage(null, null, null, 1.0,
                            new ImageUsage(new ImageMeter(258.0, null, null), null),
                            new AudioUsage(null, new AudioMeter(null, 2.0)),
                            null,
                            new Experimental(20.0, null)),
                    usage(null, null, null, 2.0,
                            new ImageUsage(new ImageMeter(10.0, 1.0, null), new ImageMeter(null, 2.0, null)),
                            null,
                            new VideoUsage(null, new VideoMeter(null, 4.0)),
                            new Experimental(5.0, 3.0)));
            expect(total).toEqual(usage(null, null, null, 3.0,
                    new ImageUsage(new ImageMeter(268.0, 1.0, null), new ImageMeter(null, 2.0, null)),
                    new AudioUsage(null, new AudioMeter(null, 2.0)),
                    new VideoUsage(null, new VideoMeter(null, 4.0)),
                    new Experimental(25.0, 3.0)));
        }
    }

    static ToolCallPart callOf(StreamEvent event) {
        return Loop.toolCalls(step(event)).get(0);
    }
}
