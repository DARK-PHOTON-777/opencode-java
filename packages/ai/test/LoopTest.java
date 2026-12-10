package opencode.ai;

import static effect4j.test.Expect.expect;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Eff;
import effect4j.Layer;
import effect4j.Stream;
import effect4j.test.T;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.Testing.Controls;
import opencode.ai.Text.LLMLoopInput;
import opencode.ai.Text.LLMRequestInput;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;
import opencode.ai.ToolRuntime.DispatchResult;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.ProviderInternalError;
import opencode.ai.schema.Events.Cost;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.StepFinish;
import opencode.ai.schema.Events.StepStart;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Events.ToolInputError;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Tools.ToolResultValue;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code ai/test/loop.test.ts} (describes {@code "ai.loop"} and {@code "ai.collect"}), run against the scripted
 * {@link Testing} model.
 *
 * <p>Deviation: a tool's Effect {@code Schema.Struct} input or output is given as the JSON Schema it compiles to, since
 * the effect4j shim has no Schema-to-JSON-Schema generator yet. The tool still decodes nothing, so cases that assert on
 * invalid input or on a schema-typed object are disabled.
 */
class LoopTest {
    static final Model MODEL = new Model("language", "fictional-model", "fixture", null, Map.of());

    static final Map<String, Object> PATH_INPUT = Map.of(
            "type", "object",
            "properties", Map.of("path", Map.of("type", "string")),
            "required", List.of("path"),
            "additionalProperties", false);

    static final Map<String, Object> STRING = Map.of("type", "string");

    static Tool readFile() {
        return Tool.tool("read_file", "Read a file.", PATH_INPUT, STRING,
                (Tool.Executor) (input, context) -> {
                    String path = String.valueOf(((Map<?, ?>) input).get("path"));
                    return path.equals("missing.txt")
                            ? Effect.<Object, ToolFailure>fail(new ToolFailure("No such file: " + path))
                            : Effect.<Object, ToolFailure>succeed("hello");
                },
                null, null);
    }

    static Map<String, Object> input(Object... keyValues) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) out.put((String) keyValues[i], keyValues[i + 1]);
        return out;
    }

    /** Upstream {@code ai.loop}: a model call loop with the given tools, prompt, and until. */
    static Effect<Stream<StreamEvent, AIError>, Object> loopOf(List<Object> tools,
            java.util.function.Function<List<TextResponse>, Boolean> until) {
        return Effect.succeed(Text.loop(new LLMLoopInput(prompt("Read the file.", null), tools, until), null));
    }

    static LLMRequestInput prompt(String text, Object toolChoice) {
        return new LLMRequestInput(MODEL, null, null, toolChoice, null, null, null, text, null, null, null, null, null, null);
    }

    static LLMRequestInput promptWithTools(String text, List<Object> tools) {
        return new LLMRequestInput(MODEL, null, tools, null, null, null, null, text, null, null, null, null, null, null);
    }

    /** Runs {@code body} with a fresh {@link Testing} layer: the body's effects see the {@code AI} service and controls. */
    static final ThreadLocal<Context> SERVICES = new ThreadLocal<>();

    static <A> A run(Eff.Body<A> body) {
        Context base = Context.make(effect4j.Scope.TAG, effect4j.Scope.makeUnsafe());
        Context services = T.run(Layer.build(Testing.testLayer()), base);
        SERVICES.set(services);
        try {
            return T.run(Eff.fn(body), services);
        } finally {
            SERVICES.remove();
        }
    }

    /** Provides the test layer's services to an effect that is run outside the body (e.g. by {@code T.fail}). */
    static <A, E> Effect<A, E> provided(Effect<A, E> eff) {
        return Effect.provide(eff, SERVICES.get());
    }

    /** Drains a stream inside the test layer's services. */
    static <A> List<A> drain(Stream<A, AIError> stream) {
        return Eff.await(provided(Stream.runCollect(stream)));
    }

    /** The events of an {@code ai.loop} run (drained). */
    static List<StreamEvent> collectLoop(List<Object> tools, java.util.function.Function<List<TextResponse>, Boolean> until) {
        return drain((Text.loop(new LLMLoopInput(prompt("Read the file.", null), tools, until), null)));
    }

    static List<StreamEvent> ofType(List<StreamEvent> events, String type) {
        return events.stream().filter(e -> e.type().equals(type)).toList();
    }

    @Nested
    @DisplayName("ai.loop")
    class AiLoop {
        @Test
        @DisplayName("runs tool calls and sends the full assistant turn back to the model")
        void runsToolCallsAndSendsFullAssistantTurn() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.toolCalls(
                                StreamEvent.textStart("text-1", null),
                                StreamEvent.textDelta("text-1", "Reading.", null),
                                StreamEvent.textEnd("text-1", null, null),
                                StreamEvent.toolCall("call-1", "read_file", null, input("path", "a.txt"), null, null)),
                        Testing.text("The file says hello.", "text-2")));

                List<StreamEvent> events = drain((Text.loop(
                        new LLMLoopInput(prompt("Read the file.", null), List.of(readFile()), null), null)));
                List<LLMRequest> requests = Eff.await(client.requests());

                expect(requests.get(0).tools().stream().map(t -> ((opencode.ai.schema.Tools.ToolDefinition) t).name()).toList())
                        .toEqual(List.of("read_file"));
                expect(requests.get(1).messages().stream().map(Message::role).toList())
                        .toEqual(List.of("user", "assistant", "tool"));
                List<?> assistant = requests.get(1).messages().get(1).content();
                expect(assistant.size()).toBe(2);
                expect(((TextPart) assistant.get(0)).text()).toBe("Reading.");
                ToolCallPart call = (ToolCallPart) assistant.get(1);
                expect(call.id()).toBe("call-1");
                expect(call.name()).toBe("read_file");
                expect(call.input()).toEqual(input("path", "a.txt"));
                ToolResultPart result = (ToolResultPart) requests.get(1).messages().get(2).content().get(0);
                expect(result.result()).toEqual(new ToolResultValue("text", "hello"));
                List<StreamEvent> results = ofType(events, "tool-result");
                expect(results.size()).toBe(1);
                expect(((ToolResult) results.get(0)).id()).toBe("call-1");
                expect(((ToolResult) results.get(0)).result()).toEqual(new ToolResultValue("text", "hello"));
                expect(ofType(events, "step-start").stream().map(e -> ((StepStart) e).index()).toList()).toEqual(List.of(0, 1));
                expect(ofType(events, "step-finish").stream().map(e -> ((StepFinish) e).index()).toList()).toEqual(List.of(0, 1));
                expect(ofType(events, "finish").size()).toBe(1);
                expect(events.get(events.size() - 1).type()).toBe("finish");
                return null;
            });
        }

        @Test
        @DisplayName("ends with one finish carrying the final reason and usage summed across steps")
        void endsWithOneFinishWithSummedUsage() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.complete(new opencode.ai.schema.Events.FinishDetails("tool-calls", null, null),
                                Testing.usage(Map.of("inputTokens", 10.0, "outputTokens", 4.0, "contextTokens", 10.0,
                                        "cost", new Cost(0.5, "provider"))),
                                StreamEvent.toolCall("call-1", "read_file", null, input("path", "a.txt"), null, null)),
                        Testing.complete(new opencode.ai.schema.Events.FinishDetails("stop", null, null),
                                Testing.usage(Map.of("inputTokens", 20.0, "outputTokens", 6.0, "contextTokens", 20.0)),
                                StreamEvent.textDelta("text-1", "Done.", null))));

                List<StreamEvent> events = collectLoop(List.of(readFile()), null);

                expect(ofType(events, "step-finish").stream().map(e -> ((StepFinish) e).usage().inputTokens()).toList())
                        .toEqual(List.of(10.0, 20.0));
                List<StreamEvent> finishes = ofType(events, "finish");
                expect(finishes.size()).toBe(1);
                expect(events.get(events.size() - 1)).toBe(finishes.get(0));
                Finish finish = (Finish) finishes.get(0);
                expect(finish.reason()).toBe("stop");
                expect(finish.usage().inputTokens()).toBe(30.0);
                expect(finish.usage().outputTokens()).toBe(10.0);
                expect(finish.usage().contextTokens()).toBe(20.0);
                expect(finish.usage().cost()).toEqual(new Cost(0.5, "provider"));
                return null;
            });
        }

        @Test
        @DisplayName("sends a failing tool back to the model as an error result")
        void sendsFailingToolBackAsErrorResult() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.toolCall("call-1", "read_file", input("path", "missing.txt")),
                        Testing.text("That file does not exist.", "text-1")));

                List<StreamEvent> events = collectLoop(List.of(readFile()), null);
                List<LLMRequest> requests = Eff.await(client.requests());

                List<StreamEvent> results = ofType(events, "tool-result");
                expect(results.size()).toBe(1);
                expect(((ToolResult) results.get(0)).id()).toBe("call-1");
                expect(((ToolResult) results.get(0)).result())
                        .toEqual(new ToolResultValue("error", "No such file: missing.txt"));
                expect(events.stream().filter(e -> e.type().startsWith("tool-") && !e.type().equals("tool-call")).count())
                        .toBe(1L);
                expect(((ToolResultPart) requests.get(1).messages().get(2).content().get(0)).result())
                        .toEqual(new ToolResultValue("error", "No such file: missing.txt"));
                expect(ofType(events, "text-delta").stream().map(e -> ((opencode.ai.schema.Events.TextDelta) e).text()).toList())
                        .toEqual(List.of("That file does not exist."));
                return null;
            });
        }

        @Test
        @DisplayName("runs Promise tools, projects toModelOutput and fails on a value that breaks the output schema")
        @Disabled("needs: packages/ai/src/promise-api.ts (PromiseAPI.tool) and a Schema JSON Schema generator for Schema.Number input/output")
        void runsPromiseToolsAndProjectsToModelOutput() {}

        @Test
        @DisplayName("stops when until returns true without running that step's tools")
        void stopsWhenUntilReturnsTrue() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.always(Testing.toolCall("call-1", "read_file", input("path", "a.txt"))));
                List<Integer> seen = new ArrayList<>();

                List<StreamEvent> events = collectLoop(List.of(readFile()), steps -> {
                    seen.add(steps.size());
                    ToolCallPart last = Message.toolCalls(steps.get(steps.size() - 1).message()).get(0);
                    expect(last.id()).toBe("call-1");
                    return steps.size() >= 2;
                });

                expect(seen).toEqual(List.of(1, 2));
                expect(Eff.await(client.requests()).size()).toBe(2);
                expect(ofType(events, "tool-result").size()).toBe(1);
                expect(events.get(events.size() - 1).type()).toBe("finish");
                return null;
            });
        }

        @Test
        @DisplayName("sends unparseable tool input back to the model as an error result and continues")
        void sendsUnparseableToolInputBackAsErrorResult() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.toolCalls(new ToolInputError("call-1", "read_file", null, "{\"path\": \"a.txt\"")),
                        Testing.toolCall("call-2", "read_file", input("path", "a.txt")),
                        Testing.text("The file says hello.", "text-1")));

                List<StreamEvent> events = collectLoop(List.of(readFile()), null);
                List<LLMRequest> requests = Eff.await(client.requests());
                ToolResultValue error = new ToolResultValue("error",
                        "Invalid tool arguments: the input is not valid JSON. Received: {\"path\": \"a.txt\"");

                expect(requests.size()).toBe(3);
                ToolCallPart replayed = (ToolCallPart) requests.get(1).messages().get(1).content().get(0);
                expect(replayed.id()).toBe("call-1");
                expect(replayed.name()).toBe("read_file");
                expect(replayed.input()).toEqual(Map.of());
                expect(((ToolResultPart) requests.get(1).messages().get(2).content().get(0)).result()).toEqual(error);
                expect(ofType(events, "tool-result").stream().map(e -> ((ToolResult) e).result()).toList())
                        .toEqual(List.of(error, new ToolResultValue("text", "hello")));
                return null;
            });
        }

        @Test
        @DisplayName("stops at the output token limit without running the step's tool calls")
        void stopsAtOutputTokenLimit() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(Testing.complete(new opencode.ai.schema.Events.FinishDetails("length", null, null), null,
                        StreamEvent.toolCall("call-1", "read_file", null, input("path", "a.txt"), null, null),
                        new ToolInputError("call-2", "read_file", null, "{\"path\": \"b"))));

                List<StreamEvent> events = collectLoop(List.of(readFile()), null);

                expect(Eff.await(client.requests()).size()).toBe(1);
                expect(ofType(events, "tool-result").size()).toBe(0);
                StreamEvent last = events.get(events.size() - 1);
                expect(last.type()).toBe("finish");
                expect(((Finish) last).reason()).toBe("length");
                return null;
            });
        }

        @Test
        @DisplayName("forces the caller's toolChoice on the first step only")
        void forcesToolChoiceOnFirstStepOnly() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.toolCall("call-1", "read_file", input("path", "a.txt")),
                        Testing.text("The file says hello.", "text-1")));

                drain(Text.loop(new LLMLoopInput(prompt("Read the file.",
                        new opencode.ai.schema.Messages.ToolChoice.Mode("required", true)), List.of(readFile()), null), null));
                List<LLMRequest> requests = Eff.await(client.requests());

                expect(requests.stream().map(r -> r.toolChoice().type()).toList()).toEqual(List.of("required", "auto"));
                expect(requests.stream().map(r -> r.toolChoice().disableParallelToolUse()).toList())
                        .toEqual(List.of(true, true));
                return null;
            });
        }

        @Test
        @DisplayName("keeps the answer tool forced on every step with schema")
        @Disabled("needs: a Schema JSON Schema generator (LLMRequestInput.schema builds a hidden answer tool from a Schema)")
        void keepsAnswerToolForcedWithSchema() {}

        @Test
        @DisplayName("ends each step without reading its tool-input deltas' partial input")
        @Disabled("needs: lazy tool-input-delta input getter; Java records read the input field eagerly so the read count is untestable")
        void endsEachStepWithoutReadingPartialInput() {}

        @Test
        @DisplayName("fails without running tools when a step's stream fails")
        void failsWithoutRunningToolsWhenStreamFails() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(Testing.failAfter(
                        new AIError(new ProviderInternalError("Overloaded", null, null, null, null)),
                        new StepStart(0),
                        StreamEvent.toolCall("call-1", "read_file", null, input("path", "a.txt"), null, null))));

                AIError error = (AIError) T.fail(provided(Loop.collect(Text.loop(
                        new LLMLoopInput(prompt("Read the file.", null), List.of(readFile()), null), null))));

                expect(Eff.await(client.requests()).size()).toBe(1);
                expect(((ProviderInternalError) error.reason()).message()).toBe("Overloaded");
                expect(error.partial() == null ? null
                        : Message.toolCalls(error.partial().message()).stream().map(ToolCallPart::id).toList())
                        .toEqual(List.of("call-1"));
                return null;
            });
        }

        @Test
        @DisplayName("sends tools in array order, after wire entries given before them")
        void sendsToolsInArrayOrder() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(Testing.text("Done.", "text-1")));
                Tool search = Tool.tool("search", "Search.", STRING);

                Eff.await(provided(Text.generate(promptWithTools("Hi.", List.of(
                        new opencode.ai.schema.Tools.ToolDefinitionInput("hosted", "Hosted.", Map.of(), null, null, null, null),
                        readFile(), search)), null)));

                List<String> names = Eff.await(client.requests()).get(0).tools().stream()
                        .map(t -> ((opencode.ai.schema.Tools.ToolDefinition) t).name()).toList();
                expect(names).toEqual(List.of("hosted", "read_file", "search"));
                return null;
            });
        }

        @Test
        @DisplayName("fails the request when two tools share a name")
        void failsWhenTwoToolsShareAName() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Tool copy = Tool.tool("read_file", "Read again.", STRING);
                AIError loop = (AIError) T.fail(provided(Loop.collect(Text.loop(
                        new LLMLoopInput(prompt("Hi.", null), List.of(readFile(), readFile()), null), null))));
                AIError generate = (AIError) T.fail(provided(Text.generate(promptWithTools("Hi.", List.of(readFile(), copy)), null)));

                expect(((opencode.ai.schema.Errors.InvalidRequestError) loop.reason()).message()).toBe("Duplicate tool name: read_file");
                expect(((opencode.ai.schema.Errors.InvalidRequestError) generate.reason()).message()).toBe("Duplicate tool name: read_file");
                expect(Eff.await(client.requests()).size()).toBe(0);
                return null;
            });
        }

        @Test
        @DisplayName("fails untyped input that has neither or both of prompt and messages")
        void failsUntypedInputWithNeitherOrBothPromptAndMessages() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                String message = "Pass exactly one of `prompt` or `messages`, not both or neither";
                AIError neither = (AIError) T.fail(provided(Text.generate(new LLMRequestInput(MODEL, null, null, null, null, null, null,
                        null, null, null, null, null, null, null), null)));
                AIError both = (AIError) T.fail(provided(Loop.collect(Text.loop(new LLMLoopInput(
                        new LLMRequestInput(MODEL, null, null, null, null, null, null, "Hi.", List.of(), null, null, null, null, null),
                        List.of(readFile()), null), null))));

                expect(((opencode.ai.schema.Errors.InvalidRequestError) neither.reason()).message()).toBe(message);
                expect(((opencode.ai.schema.Errors.InvalidRequestError) both.reason()).message()).toBe(message);
                expect(() -> Text.request(new LLMRequestInput(MODEL, "Be brief.", null,
                        null, null, null, null, null, null, null, null, null, null, null))).toThrow(message);
                expect(Eff.await(client.requests()).size()).toBe(0);
                return null;
            });
        }
    }

    @Nested
    @DisplayName("ai.collect")
    class AiCollect {
        @Test
        @DisplayName("folds a stream into one step whose finish carries the message and usage")
        void foldsStreamIntoOneStep() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(Testing.textWithUsage("Hello.", "text-1", 7)));

                List<StreamEvent> events = drain((Text.stream(prompt("Say hello.", null), null)));
                Finish finish = (Finish) ofType(events, "finish").get(0);
                expect(((TextPart) finish.message().content().get(0)).text()).toBe("Hello.");
                expect(finish.usage().inputTokens()).toBe(7.0);

                Eff.await(client.push(Testing.textWithUsage("Hello.", "text-1", 7)));
                Loop.Collected result = (Loop.Collected) Eff.await(provided(Loop.collect(Text.stream(prompt("Say hello.", null), null))));
                expect(Message.text(result.message())).toBe("Hello.");
                expect(result.steps().size()).toBe(1);
                expect(result.messages()).toEqual(List.of(result.steps().get(0).message()));
                expect(result.message()).toBe(result.steps().get(0).message());
                expect(result.steps().get(0).usage().inputTokens()).toBe(7.0);
                expect(result.steps().get(0).finish()).toEqual(new opencode.ai.schema.Events.FinishDetails("stop", null, null));
                expect(finish.message().content()).toEqual(result.steps().get(0).message().content());
                expect(result.usage().inputTokens()).toBe(7.0);
                expect(result.finish().reason()).toBe("stop");
                return null;
            });
        }

        @Test
        @DisplayName("folds a loop into its steps, one message per step and tool result, and the total usage")
        void foldsLoopIntoSteps() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.complete(new opencode.ai.schema.Events.FinishDetails("tool-calls", null, null),
                                Testing.usage(Map.of("inputTokens", 10.0)),
                                StreamEvent.textStart("text-1", null),
                                StreamEvent.textDelta("text-1", "Reading.", null),
                                StreamEvent.textEnd("text-1", null, null),
                                StreamEvent.toolCall("call-1", "read_file", null, input("path", "a.txt"), null, null)),
                        Testing.complete(new opencode.ai.schema.Events.FinishDetails("stop", null, null),
                                Testing.usage(Map.of("inputTokens", 20.0)),
                                StreamEvent.textDelta("text-2", "The file says hello.", null))));

                Loop.Collected result = (Loop.Collected) Eff.await(provided(Loop.collect(
                        Text.loop(new LLMLoopInput(prompt("Read the file.", null), List.of(readFile()), null), null))));
                List<LLMRequest> requests = Eff.await(client.requests());

                expect(Message.text(result.message())).toBe("The file says hello.");
                expect(result.steps().stream().map(s -> Message.text(s.message())).toList())
                        .toEqual(List.of("Reading.", "The file says hello."));
                expect(result.steps().stream().map(s -> s.usage().inputTokens()).toList()).toEqual(List.of(10.0, 20.0));
                expect(result.usage().inputTokens()).toBe(30.0);
                expect(result.messages().stream().map(Message::role).toList()).toEqual(List.of("assistant", "tool", "assistant"));
                expect(result.messages().subList(0, 2)).toEqual(requests.get(1).messages().subList(1, 3));
                return null;
            });
        }

        @Test
        @DisplayName("gives each error result for unparseable tool input its call, as the loop sent it")
        void givesErrorResultItsCall() {
            run(() -> {
                Controls client = Eff.await(Testing.Test.asEffect());
                Eff.await(client.push(
                        Testing.toolCalls(new ToolInputError("call-1", "read_file", null, "{\"path\": \"a.txt\"")),
                        Testing.text("Sorry.", "text-1")));

                Loop.Collected result = (Loop.Collected) Eff.await(provided(Loop.collect(
                        Text.loop(new LLMLoopInput(prompt("Read the file.", null), List.of(readFile()), null), null))));
                List<LLMRequest> requests = Eff.await(client.requests());

                expect(result.messages().stream().map(Message::role).toList()).toEqual(List.of("assistant", "tool", "assistant"));
                ToolCallPart call = (ToolCallPart) result.messages().get(0).content().get(0);
                expect(call.id()).toBe("call-1");
                expect(call.name()).toBe("read_file");
                expect(call.input()).toEqual(Map.of());
                expect(result.messages().subList(0, 2)).toEqual(requests.get(1).messages().subList(1, 3));
                return null;
            });
        }

        @Test
        @DisplayName("carries the decoded object when the stream has a schema")
        @Disabled("needs: a Schema JSON Schema generator and decoded object support in Text.stream (schema input)")
        void carriesDecodedObjectWhenStreamHasSchema() {}

        @Test
        @DisplayName("fails when the stream ends without a finish event")
        void failsWhenStreamEndsWithoutFinish() {
            run(() -> {
                AIError error = (AIError) T.fail(provided(Loop.collect(Stream.make(new StepStart(0)))));
                expect(((opencode.ai.schema.Errors.InvalidProviderOutputError) error.reason()).classification()).toBe("incomplete-stream");
                return null;
            });
        }
    }
}
