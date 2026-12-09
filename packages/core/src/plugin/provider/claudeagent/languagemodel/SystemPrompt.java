package opencode.core.plugin.provider.claudeagent.languagemodel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Port of claude-agent/language-model/system-prompt.ts (namespace ClaudeSystemPrompt). Prompt = list of JSON message maps. */
public final class SystemPrompt {
    private SystemPrompt() {}

    public static final String AGENT_OPTION = "claudeCodeAgent";
    public static final String INSTRUCTIONS_OPTION = "claudeCodeInstructions";

    private static final String PRIMARY_APPEND =
            "<runtime_info>You are running in OpenCode through the Claude Code harness. Mention this only when asked.</runtime_info>";

    private static Map<String, Object> primary(String append) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "preset");
        m.put("preset", "claude_code");
        // Agent changes must take effect when a process resumes the same native session.
        m.put("snapshot", false);
        m.put("append", append);
        return m;
    }

    public static Map<String, Object> make() {
        return make(null, null);
    }

    public static Map<String, Object> make(String role, String instructions) {
        List<String> blocks = new ArrayList<>();
        blocks.add(PRIMARY_APPEND);
        if (role != null && !role.isEmpty()) blocks.add("# Agent role (from OpenCode)\n" + role);
        if (instructions != null && !instructions.isEmpty()) blocks.add(instructions);
        return primary(String.join("\n\n", blocks));
    }

    public static String utility(List<Map<String, Object>> prompt) {
        List<String> blocks = new ArrayList<>();
        for (Map<String, Object> message : prompt) {
            if ("system".equals(message.get("role"))) blocks.add(String.valueOf(message.get("content")));
        }
        String joined = String.join("\n\n", blocks);
        return joined.isEmpty() ? "You are a text generation helper. Return only the requested output." : joined;
    }
}
