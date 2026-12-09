package opencode.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.provider.ChatTypes.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import opencode.ai.Loop.ChatModel;

class LoopTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Scripted model: each call emits the next script entry. */
    static final class Script implements ChatModel {
        record Turn(String text, List<ToolCall> calls, String reason, Usage usage) {}
        final List<Turn> turns;
        final List<Request> seen = new ArrayList<>();
        int i = 0;
        Script(Turn... t) { turns = List.of(t); }
        public Effect<Finish, effect4j.provider.ProviderError> stream(Request r, Consumer<Event> on) {
            return Effect.sync(() -> {
                seen.add(r);
                Turn t = turns.get(Math.min(i++, turns.size() - 1));
                if (!t.text().isEmpty()) on.accept(new TextDelta(t.text()));
                t.calls().forEach(c -> on.accept(new ToolCallComplete(c)));
                Finish f = new Finish(t.reason(), t.usage());
                on.accept(f);
                return f;
            });
        }
    }

    static Tool echo() {
        return new Tool("echo", "echo", JSON.createObjectNode(),
                (in, ctx) -> Effect.succeed("echo:" + in.path("msg").asText()));
    }

    static Request req() {
        return new Request("m", List.of(Message.user("hi")), List.of(), null, null);
    }

    static ToolCall call(String id, String name, String args) { return new ToolCall(id, name, args); }

    @Test
    void toolThenFinalText() {
        var c = call("c1", "echo", "{\"msg\":\"yo\"}");
        var model = new Script(
                new Script.Turn("", List.of(c), "tool-calls", new Usage(10, 2)),
                new Script.Turn("done", List.of(), "stop", new Usage(15, 3)));
        List<Event> events = new ArrayList<>();
        var r = Effect.runSync(Loop.run(model, req(), List.of(echo()), 5, events::add));
        assertThat(r.messages()).hasSize(3);
        assertThat(r.messages().get(0).role()).isEqualTo("assistant");
        assertThat(r.messages().get(0).toolCalls()).containsExactly(c);
        assertThat(r.messages().get(1).role()).isEqualTo("tool");
        assertThat(r.messages().get(1).toolCallId()).isEqualTo("c1");
        assertThat(r.messages().get(1).content()).isEqualTo("echo:yo");
        assertThat(r.messages().get(2).content()).isEqualTo("done");
        assertThat(r.text()).isEqualTo("done");
        assertThat(r.usage()).isEqualTo(new Usage(25, 5));
        assertThat(r.steps()).hasSize(2);
        assertThat(r.finish().reason()).isEqualTo("stop");
        assertThat(events).anyMatch(e -> e instanceof ToolCallComplete);
        // second request carries history and tool specs
        assertThat(model.seen.get(1).messages()).hasSize(3);
        assertThat(model.seen.get(0).tools()).extracting(ToolSpec::name).containsExactly("echo");
    }

    @Test
    void unknownToolYieldsErrorMessageAndContinues() {
        var model = new Script(
                new Script.Turn("", List.of(call("c1", "nope", "{}")), "tool-calls", new Usage(1, 1)),
                new Script.Turn("ok", List.of(), "stop", new Usage(1, 1)));
        var r = Effect.runSync(Loop.run(model, req(), List.of(echo()), 5, null));
        assertThat(r.messages().get(1).content()).contains("No tool named \"nope\"");
        assertThat(r.text()).isEqualTo("ok");
    }

    @Test
    void lengthFinishStopsWithoutRunningTools() {
        var model = new Script(new Script.Turn("cut", List.of(call("c1", "echo", "{")), "length", new Usage(1, 1)));
        var r = Effect.runSync(Loop.run(model, req(), List.of(echo()), 5, null));
        assertThat(r.steps()).hasSize(1);
        assertThat(r.messages()).hasSize(1);
        assertThat(r.finish().reason()).isEqualTo("length");
    }

    @Test
    void maxStepsRespected() {
        var model = new Script(new Script.Turn("", List.of(call("c1", "echo", "{}")), "tool-calls", new Usage(1, 1)));
        var r = Effect.runSync(Loop.run(model, req(), List.of(echo()), 3, null));
        assertThat(r.steps()).hasSize(3);
        assertThat(model.seen).hasSize(3);
        assertThat(r.finish().reason()).isEqualTo("tool-calls");
        assertThat(r.usage()).isEqualTo(new Usage(3, 3));
    }

    @Test
    void addUsageHandlesNulls() {
        assertThat(Loop.addUsage(null, null)).isNull();
        assertThat(Loop.addUsage(new Usage(1, 2), null)).isEqualTo(new Usage(1, 2));
        assertThat(Loop.addUsage(null, new Usage(1, 2))).isEqualTo(new Usage(1, 2));
    }
}
