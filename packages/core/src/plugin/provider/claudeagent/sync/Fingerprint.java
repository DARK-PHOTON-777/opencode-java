package opencode.core.plugin.provider.claudeagent.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Port of claude-agent/sync/fingerprint.ts (namespace Fingerprint).
 * A LanguageModelV3Prompt is a List of JSON-shaped maps ({role, content:[parts]}); file part data may be String,
 * java.net.URI/URL (URL upstream), byte[] or ByteBuffer-like byte[].
 */
public final class Fingerprint {
    private Fingerprint() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    public record Group(String hash, String role, int start, int end) {}

    /** Anything with a hash (SessionRecord.Checkpoint upstream is structural). */
    public interface Hashed {
        String hash();
    }

    private static String quote(Object s) {
        try {
            return JSON.writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String number(Number n) {
        if (n instanceof Double || n instanceof Float) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return "null";
            if (d == Math.rint(d) && Math.abs(d) < 1e21) return Long.toString((long) d);
        }
        return n.toString();
    }

    @SuppressWarnings("unchecked")
    static String canonical(Object value) {
        if (value instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object o : list) out.add(canonical(o));
            return "[" + String.join(",", out) + "]";
        }
        if (value instanceof Map<?, ?> m) {
            Map<String, Object> object = (Map<String, Object>) m;
            List<String> fields = new ArrayList<>();
            for (String key : new TreeMap<>(object).keySet()) {
                if (object.get(key) != null || isNullValue(object, key)) {
                    fields.add(quote(key) + ":" + canonical(object.get(key)));
                }
            }
            return "{" + String.join(",", fields) + "}";
        }
        if (value == null) return "null";
        if (value instanceof Number n) return number(n);
        if (value instanceof Boolean b) return b.toString();
        return quote(value.toString());
    }

    // Java maps cannot tell undefined from null; a present key holding null is JSON null upstream only if it was
    // null (not undefined). We treat present-null as undefined (dropped), matching how TS callers omit absent fields.
    private static boolean isNullValue(Map<String, Object> m, String key) {
        return false;
    }

    static String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(value).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> m(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> obj(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    // opencode sends thinking and provider options differently depending on the target model, so they don't count.
    @SuppressWarnings("unchecked")
    private static List<Object> visible(Map<String, Object> message) {
        List<Object> parts = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Object p : (List<Object>) message.get("content")) {
            Map<String, Object> part = m(p);
            String type = (String) part.get("type");
            if ("reasoning".equals(type)) continue;
            if ("text".equals(type)) {
                text.append((String) part.get("text"));
                continue;
            }
            if (text.length() > 0) parts.add(obj("type", "text", "text", text.toString()));
            text.setLength(0);
            if ("file".equals(type)) {
                Object d = part.get("data");
                String data;
                if (d instanceof java.net.URL u) data = u.toString();
                else if (d instanceof URI u) data = u.toString();
                else if (d instanceof String s) data = s;
                else if (d instanceof byte[] b) data = Base64.getEncoder().encodeToString(b);
                else if (d instanceof java.nio.ByteBuffer bb) {
                    byte[] b = new byte[bb.remaining()];
                    bb.duplicate().get(b);
                    data = Base64.getEncoder().encodeToString(b);
                } else throw new IllegalArgumentException("unsupported file data: " + d);
                parts.add(obj("type", type, "mediaType", part.get("mediaType"), "data", data));
                continue;
            }
            if ("tool-call".equals(type)) {
                parts.add(obj("type", type, "id", part.get("toolCallId"), "name", part.get("toolName"), "input", part.get("input")));
                continue;
            }
            if ("tool-result".equals(type)) {
                Map<String, Object> output = new LinkedHashMap<>(m(part.get("output")));
                output.remove("providerOptions");
                if ("content".equals(output.get("type"))) {
                    List<Object> value = new ArrayList<>();
                    for (Object item : (List<Object>) output.get("value")) {
                        Map<String, Object> copy = new LinkedHashMap<>(m(item));
                        copy.remove("providerOptions");
                        value.add(copy);
                    }
                    output.put("value", value);
                }
                parts.add(obj("type", type, "id", part.get("toolCallId"), "name", part.get("toolName"), "output", output));
            }
        }
        if (text.length() > 0) parts.add(obj("type", "text", "text", text.toString()));
        return parts;
    }

    // OpenCode lowers tool attachments into this separate user message.
    @SuppressWarnings("unchecked")
    public static boolean isToolMedia(Map<String, Object> message) {
        if (!"user".equals(message.get("role"))) return false;
        List<Object> content = (List<Object>) message.get("content");
        if (content.size() <= 1) return false;
        Map<String, Object> first = m(content.get(0));
        if (!"text".equals(first.get("type")) || !"Attached media from tool result:".equals(first.get("text"))) return false;
        for (Object p : content.subList(1, content.size())) if (!"file".equals(m(p).get("type"))) return false;
        return true;
    }

    public static List<Group> groups(List<Map<String, Object>> prompt) {
        return groups(prompt, List.of());
    }

    public static List<Group> groups(List<Map<String, Object>> prompt, List<? extends Hashed> prefix) {
        List<Group> groups = new ArrayList<>();
        int i = 0;
        while (i < prompt.size()) {
            Map<String, Object> message = prompt.get(i);
            int start = i;
            i++;
            String role = (String) message.get("role");
            if ("system".equals(role)) continue;
            List<Object> parts = visible(message);
            if (parts.isEmpty()) continue;
            List<String> members = new ArrayList<>();
            members.add(hash(parts));
            if ("user".equals(role)) {
                while (i < prompt.size()) {
                    // A submitted input remains a boundary even when a later user message arrives without a visible reply.
                    Hashed checkpoint = groups.size() < prefix.size() ? prefix.get(groups.size()) : null;
                    List<String> sorted = new ArrayList<>(members);
                    Collections.sort(sorted);
                    if (checkpoint != null && hash(obj("role", role, "members", sorted)).equals(checkpoint.hash())) break;
                    Map<String, Object> next = prompt.get(i);
                    if (!"user".equals(next.get("role"))) break;
                    members.add(hash(visible(next)));
                    i++;
                }
                Collections.sort(members);
            }
            if ("tool".equals(role)) {
                Map<String, Object> next = i < prompt.size() ? prompt.get(i) : null;
                if (next != null && "user".equals(next.get("role")) && isToolMedia(next)) {
                    members.add(hash(visible(next)));
                    i++;
                }
            }
            groups.add(new Group(hash(obj("role", role, "members", members)), role, start, i));
        }
        return groups;
    }
}
