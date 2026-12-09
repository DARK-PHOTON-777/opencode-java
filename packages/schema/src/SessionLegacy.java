package opencode.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as SessionLegacy from "./session-legacy.js"}.
 *
 * Storage and wire compatibility for current-architecture data written before v2.1 (not V1 contracts). Native data
 * was then named {@code state} or {@code providerState}, a tool's result native data {@code resultState} or
 * {@code providerResultState}, summary compactions stored the text of the messages they kept in {@code recent}, and
 * provider compactions stored their replacement window in {@code providerContext}. Data are plain
 * {@code Map<String,Object>} / {@code List<Object>} trees (ordered).
 */
public final class SessionLegacy {
    private SessionLegacy() {}

    private static final Map<String, String[]> renames = Map.of(
        "session.text.ended", new String[] {"state", "native"},
        "session.reasoning.started", new String[] {"state", "native"},
        "session.reasoning.ended", new String[] {"state", "native"},
        "session.tool.called", new String[] {"state", "native"},
        "session.step.ended", new String[] {"providerState", "native"},
        "session.step.failed", new String[] {"providerState", "native"},
        "session.tool.success", new String[] {"resultState", "native"},
        "session.tool.failed", new String[] {"resultState", "native"});

    /** Upgrades a durable event payload by event type. */
    public static Object event(String type, Object data) {
        if (!isRecord(data)) return data;
        Map<String, Object> d = rec(data);
        if (type.equals("session.message.content.updated")) return content(d);
        // Messages carry a legacy compaction's kept text; its events have no reader for it.
        if (type.equals("session.compaction.started")) return omit(d, "recent");
        if (type.equals("session.compaction.ended"))
            return providerContext(omit(rename(d, "providerState", "native"), "recent"));
        String[] entry = renames.get(type);
        return entry != null ? rename(d, entry[0], entry[1]) : d;
    }

    /** Upgrades a projected message's data by message type. */
    public static Map<String, Object> message(Object type, Map<String, Object> data) {
        if ("assistant".equals(type)) return content(rename(data, "providerState", "native"));
        if ("compaction".equals(type)) return providerContext(recent(rename(data, "providerState", "native")));
        return data;
    }

    /** Upgrades complete messages, such as those in an exported session, before decoding. */
    public static List<Object> messages(List<?> values) {
        List<Object> out = new ArrayList<>();
        for (Object value : values) {
            if (isRecord(value)) {
                Map<String, Object> m = rec(value);
                out.add(message(m.get("type"), m));
            } else {
                out.add(value);
            }
        }
        return out;
    }

    private static Map<String, Object> content(Map<String, Object> data) {
        if (!(data.get("content") instanceof List<?> list)) return data;
        List<Object> parts = new ArrayList<>();
        for (Object p : list) parts.add(part(p));
        Map<String, Object> out = new LinkedHashMap<>(data);
        out.put("content", parts);
        return out;
    }

    /** Upgrades an assistant content part written before v2.1. */
    public static Object part(Object value) {
        if (!isRecord(value)) return value;
        Map<String, Object> v = rec(value);
        Object type = v.get("type");
        if ("text".equals(type) || "reasoning".equals(type)) return rename(v, "state", "native");
        // A tool part's own `state` is its lifecycle status, not native data.
        if ("tool".equals(type)) return toolResult(rename(v, "providerState", "native"));
        return value;
    }

    /** Kept text a summary compaction stored before it referenced {@code metadata.keepID}; replay still reads it. */
    private static Map<String, Object> recent(Map<String, Object> data) {
        Object text = data.get("recent");
        Map<String, Object> rest = omit(data, "recent");
        if (!(text instanceof String s) || s.isEmpty()) return rest;
        Map<String, Object> metadata = isRecord(rest.get("metadata")) ? rec(rest.get("metadata")) : Map.of();
        Map<String, Object> newMeta = new LinkedHashMap<>();
        newMeta.put("recent", s);
        newMeta.putAll(metadata);
        Map<String, Object> out = new LinkedHashMap<>(rest);
        out.put("metadata", newMeta);
        return out;
    }

    /** The window moves to {@code native.messages}; the {@code native} stored beside it was never replayed. */
    private static Map<String, Object> providerContext(Map<String, Object> data) {
        Object context = data.get("providerContext");
        Map<String, Object> rest = omit(data, "providerContext");
        if (!isRecord(context)) return rest;
        Object messages = rec(context).get("messages");
        Object mapped = messages;
        if (messages instanceof List<?> l) {
            List<Object> ms = new ArrayList<>();
            for (Object m : l) ms.add(media(m));
            mapped = ms;
        }
        Map<String, Object> nativ = new LinkedHashMap<>();
        nativ.put("messages", mapped);
        Map<String, Object> out = new LinkedHashMap<>(rest);
        out.put("native", nativ);
        return out;
    }

    /** Before 2.0.15, window media parts stored {@code mediaType} and base64 {@code data} directly. */
    private static Object media(Object message) {
        if (!isRecord(message) || !(rec(message).get("content") instanceof List<?> content)) return message;
        List<Object> parts = new ArrayList<>();
        for (Object p : content) {
            if (!isRecord(p)) {
                parts.add(p);
                continue;
            }
            Map<String, Object> part = rec(p);
            if (!"media".equals(part.get("type")) || part.get("media") != null || !(part.get("data") instanceof String data)) {
                parts.add(p);
                continue;
            }
            Object mediaType = part.get("mediaType");
            Map<String, Object> rest = new LinkedHashMap<>(part);
            rest.remove("mediaType");
            rest.remove("data");
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("type", "base64");
            source.put("data", data);
            source.put("mediaType", mediaType);
            Map<String, Object> mediaObj = new LinkedHashMap<>();
            mediaObj.put("source", source);
            rest.put("media", mediaObj);
            parts.add(rest);
        }
        Map<String, Object> out = new LinkedHashMap<>(rec(message));
        out.put("content", parts);
        return out;
    }

    private static Map<String, Object> omit(Map<String, Object> value, String key) {
        if (!value.containsKey(key)) return value;
        Map<String, Object> rest = new LinkedHashMap<>(value);
        rest.remove(key);
        return rest;
    }

    // Result data now merges into the tool's single `native`, as projection does for current result events.
    private static Map<String, Object> toolResult(Map<String, Object> value) {
        if (!value.containsKey("providerResultState")) return value;
        Object prs = value.get("providerResultState");
        Map<String, Object> rest = new LinkedHashMap<>(value);
        rest.remove("providerResultState");
        if (!isRecord(prs)) return rest;
        Map<String, Object> merged = new LinkedHashMap<>();
        if (isRecord(rest.get("native"))) merged.putAll(rec(rest.get("native")));
        merged.putAll(rec(prs));
        rest.put("native", merged);
        return rest;
    }

    // The current name wins when a payload carries both.
    private static Map<String, Object> rename(Map<String, Object> value, String from, String to) {
        if (!value.containsKey(from)) return value;
        Map<String, Object> rest = new LinkedHashMap<>(value);
        Object moved = rest.remove(from);
        if (rest.containsKey(to)) return rest;
        rest.put(to, moved);
        return rest;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> rec(Object o) {
        return (Map<String, Object>) o;
    }

    private static boolean isRecord(Object value) {
        return value instanceof Map<?, ?>;
    }
}
