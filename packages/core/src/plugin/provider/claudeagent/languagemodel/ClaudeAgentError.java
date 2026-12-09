package opencode.core.plugin.provider.claudeagent.languagemodel;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** Port of claude-agent/language-model/claude-agent-error.ts (namespace ClaudeAgentError). SDK messages are JSON maps. */
public final class ClaudeAgentError {
    private ClaudeAgentError() {}

    public static class Failure extends RuntimeException {
        public final boolean limited;

        public Failure(String message, boolean limited) {
            super(message);
            this.limited = limited;
        }
    }

    private static boolean truthy(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.doubleValue() != 0;
        if (o instanceof String s) return !s.isEmpty();
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    // Keep request-local diagnostics until the terminal result. A usage warning alone
    // is not a failed request, and Claude Code owns any retries before this result.
    public static Function<Map<String, Object>, Failure> make() {
        Object[] code = {null};
        Object[][] rejected = {{null}};
        return message -> {
            Object type = message.get("type");
            if ("rate_limit_event".equals(type)) {
                Map<String, Object> info = map(message.get("rate_limit_info"));
                rejected[0][0] = "rejected".equals(info.get("status")) ? info : null;
            }
            if ("assistant".equals(type) && message.get("parent_tool_use_id") == null && truthy(message.get("error"))) {
                code[0] = message.get("error");
            }
            if (!"result".equals(type)) return null;

            boolean success = "success".equals(message.get("subtype"));
            Long status = null;
            if (success && message.get("api_error_status") instanceof Number n) status = n.longValue();
            boolean httpError = status != null && status >= 400;
            if (success && !truthy(message.get("is_error")) && !httpError) return null;
            String result = (success
                            ? String.valueOf(message.get("result"))
                            : String.join("\n", ((List<?>) message.get("errors")).stream().map(String::valueOf).toList()))
                    .replace("Please run /login", "Run `claude auth login` in a terminal");
            String failure = status != null && status >= 500
                    ? (status == 529 ? "Anthropic is overloaded (529)." : "Anthropic returned HTTP " + status + ".")
                            + " Claude Code exhausted its retries. Try again shortly."
                    : result;
            Map<String, Object> rej = rejected[0][0] == null ? null : map(rejected[0][0]);
            boolean limited = "rate_limit".equals(code[0]) || (rej != null && status != null && status == 429);
            String window = rej != null && rej.get("rateLimitType") instanceof String s ? s.replace("_", " ") : null;
            String limit = limited && failure.isEmpty()
                    ? "Claude Code subscription limit reached" + (window != null && !window.isEmpty() ? " (" + window + ")" : "") + "."
                    : failure;
            // Claude Code's own limit text gives the reset in local time, so a UTC timestamp
            // here reads as a different hour for the same instant.
            String reset = "";
            if (limited && rej != null && truthy(rej.get("resetsAt"))) {
                long secs = ((Number) rej.get("resetsAt")).longValue();
                reset = " Resets at "
                        + DateTimeFormatter.ofPattern("M/d/yyyy, h:mm:ss a z", Locale.US)
                                .format(Instant.ofEpochSecond(secs).atZone(ZoneId.systemDefault()))
                        + ".";
            }
            String text = limit + reset;

            if (!text.isEmpty()) return new Failure(text, limited);
            if (status != null && status != 0) return new Failure("Claude Code could not finish its reply (HTTP " + status + ")", limited);
            return new Failure("Claude Code could not finish its reply", limited);
        };
    }
}
