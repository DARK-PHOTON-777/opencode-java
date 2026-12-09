package opencode.core.plugin.provider.claudeagent.languagemodel;

import java.util.LinkedHashMap;
import java.util.Map;

/** Port of claude-agent/language-model/usage.ts (namespace ClaudeUsage). Usage input = JSON map (null/absent = undefined). */
public final class Usage {
    private Usage() {}

    public record InputTokens(Long total, Long noCache, Long cacheRead, Long cacheWrite) {}

    public record OutputTokens(long total, long reasoning, long text) {}

    /** LanguageModelV3Usage. */
    public record Snapshot(InputTokens inputTokens, OutputTokens outputTokens) {}

    private static final class Counts {
        long input, read, write, output, reasoning;
    }

    public static final class Tracker {
        private final Map<String, Counts> messages = new LinkedHashMap<>();
        private String last;

        private static long num(Map<String, Object> m, String k) {
            return m != null && m.get(k) instanceof Number n ? n.longValue() : 0;
        }

        @SuppressWarnings("unchecked")
        public void update(String id, Map<String, Object> usage) {
            Counts saved = messages.get(id);
            Counts counts = saved != null ? saved : new Counts();
            if (saved == null) {
                messages.put(id, counts);
                last = id;
            }
            counts.input = Math.max(counts.input, num(usage, "input_tokens"));
            counts.read = Math.max(counts.read, num(usage, "cache_read_input_tokens"));
            counts.write = Math.max(counts.write, num(usage, "cache_creation_input_tokens"));
            counts.output = Math.max(counts.output, num(usage, "output_tokens"));
            Map<String, Object> details = usage.get("output_tokens_details") instanceof Map<?, ?> d ? (Map<String, Object>) d : null;
            counts.reasoning = Math.max(counts.reasoning, num(details, "thinking_tokens"));
        }

        public void result(Map<String, Object> usage) {
            // Result usage sums the whole turn; only apply it when there was a single model call.
            if (messages.size() <= 1) update(last != null ? last : "result", usage);
        }

        public Snapshot snapshot() {
            long output = 0, reasoning = 0;
            for (Counts c : messages.values()) {
                output += c.output;
                reasoning += c.reasoning;
            }
            // Context occupancy is the last API call's input, not the sum of repeated contexts.
            Counts lastCall = last == null ? null : messages.get(last);
            Long inputTotal = lastCall != null ? lastCall.input + lastCall.read + lastCall.write : null;
            return new Snapshot(
                    new InputTokens(
                            inputTotal,
                            lastCall != null ? lastCall.input : null,
                            lastCall != null ? lastCall.read : null,
                            lastCall != null ? lastCall.write : null),
                    new OutputTokens(output, reasoning, output - reasoning));
        }
    }

    public static Tracker make() {
        return new Tracker();
    }
}
