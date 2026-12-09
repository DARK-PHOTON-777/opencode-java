package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/lifecycle.ts (`export * as Lifecycle`).
// Events are appended to the caller's `events` list; every transition returns a new immutable State.

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;

public final class Lifecycle {
    private Lifecycle() {}

    /** `started`: the response has started streaming events. */
    public record State(boolean started, Set<String> text, Set<String> reasoning) {
        public State {
            text = Set.copyOf(text);
            reasoning = Set.copyOf(reasoning);
        }
    }

    public static State initial() {
        return new State(false, Set.of(), Set.of());
    }

    public static State start(State state) {
        return state.started() ? state : new State(true, state.text(), state.reasoning());
    }

    public static State textStart(State state, List<StreamEvent> events, String id, Map<String, Map<String, Object>> native_) {
        if (state.text().contains(id)) return state;
        State stepped = start(state);
        events.add(StreamEvent.textStart(id, native_));
        Set<String> text = new HashSet<>(stepped.text());
        text.add(id);
        return new State(stepped.started(), text, stepped.reasoning());
    }

    public static State textDelta(State state, List<StreamEvent> events, String id, String text, Map<String, Map<String, Object>> native_) {
        State started = textStart(state, events, id, null);
        events.add(StreamEvent.textDelta(id, text, native_));
        return started;
    }

    public static State reasoningStart(State state, List<StreamEvent> events, String id, Map<String, Map<String, Object>> native_) {
        if (state.reasoning().contains(id)) return state;
        State stepped = start(state);
        events.add(StreamEvent.reasoningStart(id, native_));
        Set<String> reasoning = new HashSet<>(stepped.reasoning());
        reasoning.add(id);
        return new State(stepped.started(), stepped.text(), reasoning);
    }

    public static State reasoningDelta(State state, List<StreamEvent> events, String id, String text,
            Map<String, Map<String, Object>> native_) {
        State started = reasoningStart(state, events, id, native_);
        events.add(StreamEvent.reasoningDelta(id, text, native_));
        return started;
    }

    /** `text`: authoritative complete value; replaces accumulated deltas when present (null otherwise). */
    public static State reasoningEnd(State state, List<StreamEvent> events, String id, Map<String, Map<String, Object>> native_,
            String text) {
        if (!state.reasoning().contains(id)) return state;
        State stepped = start(state);
        events.add(StreamEvent.reasoningEnd(id, text, native_));
        Set<String> reasoning = new HashSet<>(stepped.reasoning());
        reasoning.remove(id);
        return new State(stepped.started(), stepped.text(), reasoning);
    }

    /** `text`: authoritative complete value; replaces accumulated deltas when present (null otherwise). */
    public static State textEnd(State state, List<StreamEvent> events, String id, Map<String, Map<String, Object>> native_, String text) {
        if (!state.text().contains(id)) return state;
        State stepped = start(state);
        events.add(StreamEvent.textEnd(id, text, native_));
        Set<String> open = new HashSet<>(stepped.text());
        open.remove(id);
        return new State(stepped.started(), open, stepped.reasoning());
    }

    private static State closeOpenBlocks(State state, List<StreamEvent> events) {
        for (String id : state.reasoning()) events.add(StreamEvent.reasoningEnd(id, null, null));
        for (String id : state.text()) events.add(StreamEvent.textEnd(id, null, null));
        return new State(state.started(), Set.of(), Set.of());
    }

    /** `input`: finish details plus optional usage and native metadata. */
    public static State finish(State state, List<StreamEvent> events, FinishDetails details, Usage usage,
            Map<String, Map<String, Object>> native_) {
        State closed = closeOpenBlocks(state, events);
        events.add(StreamEvent.finish(details, usage, null, native_));
        return new State(false, closed.text(), closed.reasoning());
    }
}
