package opencode.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.provider.ChatTypes.ToolCall;
import java.time.Duration;
import java.util.List;
import opencode.ai.Tool.ToolFailure;
import opencode.ai.ToolRuntime.PendingCall;
import org.junit.jupiter.api.Test;

class ToolRuntimeTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    static Tool tool(String name, Tool.Executor ex) {
        return new Tool(name, "d", JSON.createObjectNode(), ex);
    }

    @Test
    void unknownTool() {
        var r = Effect.runSync(ToolRuntime.dispatch(List.of(), new ToolCall("1", "x", "{}")));
        assertThat(r.isError()).isTrue();
        assertThat(r.result()).isEqualTo(
                "No tool named \"x\" is currently available. Please use a tool from the available tool list.");
    }

    @Test
    void badJson() {
        var t = tool("a", (in, c) -> Effect.succeed("ok"));
        var r = Effect.runSync(ToolRuntime.dispatch(List.of(t), new ToolCall("1", "a", "{nope")));
        assertThat(r.isError()).isTrue();
        assertThat(r.result()).startsWith("Invalid tool input: ");
    }

    @Test
    void toolFailure() {
        var t = tool("a", (in, c) -> Effect.fail(new ToolFailure("boom")));
        var r = Effect.runSync(ToolRuntime.dispatch(List.of(t), new ToolCall("1", "a", "{}")));
        assertThat(r).isEqualTo(new ToolRuntime.DispatchResult("boom", true));
    }

    @Test
    void successPassesContext() {
        var t = tool("a", (in, c) -> Effect.succeed(c.id() + c.name() + in.path("k").asInt()));
        var r = Effect.runSync(ToolRuntime.dispatch(List.of(t), new ToolCall("1", "a", "{\"k\":7}")));
        assertThat(r).isEqualTo(new ToolRuntime.DispatchResult("1a7", false));
    }

    @Test
    void runToolsConcurrentInCallOrder() {
        long t0 = System.nanoTime();
        var slow = tool("slow", (in, c) -> Effect.<ToolFailure>sleep(Duration.ofMillis(300)).as("slow"));
        var fast = tool("fast", (in, c) -> Effect.succeed("fast"));
        var calls = List.of(
                new PendingCall(new ToolCall("1", "slow", "{}")),
                new PendingCall(new ToolCall("2", "fast", "{}")),
                new PendingCall(new ToolCall("3", "slow", "{}"), "bad", null),
                new PendingCall(new ToolCall("4", "fast", "{}"), null, "preset"));
        var rs = Effect.runSync(ToolRuntime.runTools(List.of(slow, fast), calls));
        assertThat(rs).extracting(ToolRuntime.DispatchResult::result).containsExactly("slow", "fast", "bad", "preset");
        assertThat(rs.get(2).isError()).isTrue();
        assertThat(System.nanoTime() - t0).isLessThan(Duration.ofMillis(2000).toNanos());
    }

    @Test
    void concurrencyOverlaps() {
        var slow = tool("slow", (in, c) -> Effect.<ToolFailure>sleep(Duration.ofMillis(400)).as("s"));
        var calls = List.of(new PendingCall(new ToolCall("1", "slow", "{}")), new PendingCall(new ToolCall("2", "slow", "{}")),
                new PendingCall(new ToolCall("3", "slow", "{}")));
        long t0 = System.nanoTime();
        Effect.runSync(ToolRuntime.runTools(List.of(slow), calls));
        assertThat(System.nanoTime() - t0).isLessThan(Duration.ofMillis(1000).toNanos());
    }
}
