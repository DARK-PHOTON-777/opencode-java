package opencode.ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolMessage;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;
import opencode.ai.schema.Tools.ToolResultValue;

/** Upstream {@code ai/src/tool-history.ts}: repairs tool call / result pairing before a request is sent. */
public final class ToolHistory {
    private ToolHistory() {}

    static final String EMPTY_TOOL_OUTPUT = "(no tool output)";
    static final String MISSING_TOOL_RESULT = "Tool result missing";

    /**
     * Fills missing local results, drops empty ones and moves system updates out of the middle of a tool exchange.
     * Returns the input list itself when nothing changed.
     */
    public static List<Message> normalizeToolHistory(List<Message> messages) {
        List<Message> normalized = new ArrayList<>();
        Map<String, ToolCallPart> pending = new LinkedHashMap<>();
        // System updates cannot sit between a tool call and its results, so they wait until every pending call is answered.
        List<Message> held = new ArrayList<>();
        Runnable releaseHeld = () -> {
            if (!pending.isEmpty()) return;
            normalized.addAll(held);
            held.clear();
        };
        Runnable appendMissingResults = () -> {
            if (!pending.isEmpty()) normalized.add(missingToolResults(pending.values()));
            pending.clear();
            releaseHeld.run();
        };

        for (Message message : messages) {
            if (message.role().equals("user") || message.role().equals("assistant")) appendMissingResults.run();

            if (message.role().equals("tool")) {
                Message tool = normalizeToolMessage((ToolMessage) message, pending);
                if (tool != null) normalized.add(tool);
                releaseHeld.run();
                continue;
            }

            if (message.role().equals("system") && !pending.isEmpty()) {
                held.add(message);
                continue;
            }

            normalized.add(message);
            if (!(message instanceof AssistantMessage assistant)) continue;
            for (ContentPart part : assistant.content()) {
                if (part instanceof ToolCallPart call && !Boolean.TRUE.equals(call.providerExecuted()))
                    pending.put(call.id(), call);
            }
        }
        appendMissingResults.run();

        if (normalized.size() == messages.size()) {
            boolean same = true;
            for (int i = 0; i < normalized.size(); i++) {
                if (normalized.get(i) != messages.get(i)) {
                    same = false;
                    break;
                }
            }
            if (same) return messages;
        }
        return normalized;
    }

    private static Message missingToolResults(Collection<ToolCallPart> calls) {
        List<ToolResultPart> content = new ArrayList<>();
        for (ToolCallPart call : calls) {
            content.add(ToolResultPart.make(new ToolResultPartInput(call.id(), call.name(), call.namespace(),
                    MISSING_TOOL_RESULT, "error", null, null, null, null)));
        }
        return new ToolMessage(null, "tool", content);
    }

    private static Message normalizeToolMessage(ToolMessage message, Map<String, ToolCallPart> pending) {
        List<ToolResultPart> content = new ArrayList<>();
        for (ToolResultPart part : message.content()) {
            if (!"tool-result".equals(part.type()) || Boolean.TRUE.equals(part.providerExecuted())) {
                content.add(part);
                continue;
            }
            ToolCallPart call = pending.get(part.id());
            if (call != null) pending.remove(part.id());
            content.add(normalizeToolResult(part, call));
        }
        if (content.isEmpty()) return null;
        boolean same = content.size() == message.content().size();
        for (int i = 0; same && i < content.size(); i++) same = content.get(i) == message.content().get(i);
        if (same) return message;
        return new ToolMessage(message.id(), "tool", content);
    }

    private static ToolResultPart normalizeToolResult(ToolResultPart part, ToolCallPart call) {
        ToolResultPart named = part;
        if (call != null && !(Objects.equals(part.name(), call.name())
                && Objects.equals(part.namespace(), call.namespace()))) {
            named = withName(part, call.name(), call.namespace());
        }
        ToolResultValue result = named.result();
        if (result.type().equals("text") && "".equals(result.value()))
            return withResult(named, new ToolResultValue("text", EMPTY_TOOL_OUTPUT));
        if (result.type().equals("error") && "".equals(result.value()))
            return withResult(named, new ToolResultValue("error", EMPTY_TOOL_OUTPUT));
        if (!result.type().equals("content")) return named;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> original = (List<Map<String, Object>>) result.value();
        List<Object> value = new ArrayList<>();
        for (Object item : original) {
            if (!(item instanceof Map<?, ?> m) || !"text".equals(m.get("type")) || !"".equals(m.get("text"))) value.add(item);
        }
        if (value.isEmpty()) return withResult(named, new ToolResultValue("text", EMPTY_TOOL_OUTPUT));
        if (value.size() == original.size()) return named;
        return withResult(named, new ToolResultValue("content", value));
    }

    private static ToolResultPart withName(ToolResultPart part, String name, String namespace) {
        return new ToolResultPart(part.type(), part.id(), name, namespace, part.result(), part.providerExecuted(),
                part.cache(), part.native_());
    }

    private static ToolResultPart withResult(ToolResultPart part, ToolResultValue result) {
        return new ToolResultPart(part.type(), part.id(), part.name(), part.namespace(), result, part.providerExecuted(),
                part.cache(), part.native_());
    }
}
