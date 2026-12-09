package opencode.core.plugin.provider.claudeagent.tools;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** Port of claude-agent/tools/names.ts (namespace ToolNames). */
public final class Names {
    private Names() {}

    public static final String PREFIX = "mcp__opencode__";

    /** LanguageModelV3FunctionTool (only the fields used here). description may be null. */
    public record FunctionTool(String name, String description) {}

    private static final Pattern OK = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String shortName(String name) {
        int limit = 64 - PREFIX.length();
        if (name.length() <= limit && OK.matcher(name).matches()) return name;
        String hash = sha256Hex(name).substring(0, 10);
        String cleaned = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        return cleaned.substring(0, Math.min(cleaned.length(), limit - 11)) + "_" + hash;
    }

    /** Upstream name: short (Java keyword-free alias of shortName). */
    public static String short_(String name) {
        return shortName(name);
    }

    // Null for a tool we did not offer. Claude Code answers those calls itself, without our hooks or server.
    public static String original(String name, List<FunctionTool> tools) {
        for (FunctionTool tool : tools) {
            if ((PREFIX + shortName(tool.name())).equals(name)) return tool.name();
        }
        return null;
    }

    // Claude Code cuts each MCP tool description at this many characters.
    private static final int DESCRIPTION_LIMIT = 2048;

    private static String slice(String s) {
        return s.substring(0, Math.min(s.length(), DESCRIPTION_LIMIT));
    }

    public static String description(FunctionTool tool) {
        String text = tool.description() == null ? "" : tool.description();
        if (!"subagent".equals(tool.name()) || text.length() <= DESCRIPTION_LIMIT) return slice(text);
        // The subagent list comes last in a long description, so move it first to keep it after the cut.
        int agents = text.indexOf("Available subagents:");
        if (agents == -1) return slice(text);
        return slice(text.substring(agents) + "\n\n" + text.substring(0, agents));
    }
}
